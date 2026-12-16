import Foundation
import Network
import Security

// A serial queue owns each connection. Only an exact match to the approved
// leaf certificate permits sending a request. No redirects or TLS early data.
private final class PinnedRequest: @unchecked Sendable {
  private let queue = DispatchQueue(label: "app.cuktech.pinned")
  private var connection: NWConnection?
  private var reply: CheckedContinuation<Data, Error>?
  private var received = Data()
  private var verified = false
  func send(_ request: URLRequest, to dest: Destination) async throws -> Data {
    guard let port = UInt16(dest.port), let endpoint = NWEndpoint.Port(rawValue: port),
      !dest.pin.isEmpty
    else { throw SyncFailure("Invalid NAS request.") }
    let message = try DSMForm.pinnedMessage(request, host: "\(dest.ip):\(dest.port)")
    return try await withCheckedThrowingContinuation { continuation in
      queue.async { [self] in
        reply = continuation
        let tls = NWProtocolTLS.Options()
        sec_protocol_options_set_min_tls_protocol_version(tls.securityProtocolOptions, .TLSv12)
        sec_protocol_options_add_tls_application_protocol(tls.securityProtocolOptions, "http/1.1")
        sec_protocol_options_set_verify_block(
          tls.securityProtocolOptions,
          { [weak self] _, trust, complete in
            let peer = sec_trust_copy_ref(trust).takeRetainedValue()
            guard let self,
              let leaf = (SecTrustCopyCertificateChain(peer) as? [SecCertificate])?.first
            else {
              complete(false)
              self?.fail("DSM did not present a certificate.")
              return
            }
            self.verified = (SecCertificateCopyData(leaf) as Data).fingerprint == dest.pin
            complete(self.verified)
            if !self.verified {
              self.fail(
                "NAS certificate mismatch. No request sent. Verify the new fingerprint independently."
              )
            }
          }, queue)
        let channel = NWConnection(
          host: NWEndpoint.Host(dest.ip), port: endpoint, using: NWParameters(tls: tls))
        connection = channel
        channel.stateUpdateHandler = { [weak self] state in
          guard let self, self.reply != nil else { return }
          switch state {
          case .ready:
            guard self.verified else {
              self.fail("Could not verify the NAS certificate. No request sent.")
              return
            }
            self.connection?.send(
              content: message,
              completion: .contentProcessed { [weak self] error in
                if let error { self?.fail("DSM request failed (\(error)).") } else { self?.read() }
              })
          case .failed(let error), .waiting(let error):
            self.fail(
              "DSM connection failed (\(error)). Check the network, HTTPS port and firewall.")
          case .cancelled: self.fail("DSM connection cancelled.")
          default: break
          }
        }
        channel.start(queue: queue)
        queue.asyncAfter(deadline: .now() + 30) { [weak self] in
          if let self, !self.verified {
            self.fail(
              "Timed out connecting to DSM before certificate verification. Check the network and HTTPS port."
            )
          }
        }
        queue.asyncAfter(deadline: .now() + 120) { [weak self] in
          self?.fail("Timed out waiting for DSM to finish the request.")
        }
      }
    }
  }
  private func read() {
    connection?.receive(minimumIncompleteLength: 1, maximumLength: 65536) {
      [weak self] data, _, done, error in
      guard let self, self.reply != nil else { return }
      if let data { self.received.append(data) }
      if self.received.count > StationResponse.maxBytes {
        self.fail("DSM response too large.")
        return
      }
      if let error {
        self.fail("Reading DSM response failed (\(error)).")
        return
      }
      if done {
        self.finish(Result { try StationResponse.parse(self.received) })
      } else {
        self.read()
      }
    }
  }
  private func fail(_ message: String) { finish(.failure(SyncFailure(message))) }
  private func finish(_ result: Result<Data, Error>) {
    let continuation = reply
    reply = nil
    connection?.cancel()
    connection = nil
    continuation?.resume(with: result)
  }
}

private final class TLSGuard: NSObject, URLSessionTaskDelegate, @unchecked Sendable {
  let preview: Bool
  private let lock = NSLock()
  private var observed = ""
  var fingerprint: String { lock.withLock { observed } }
  init(preview: Bool) {
    self.preview = preview
  }
  func urlSession(
    _ session: URLSession, task: URLSessionTask,
    willPerformHTTPRedirection response: HTTPURLResponse, newRequest request: URLRequest,
    completionHandler: @escaping (URLRequest?) -> Void
  ) { completionHandler(nil) }
  func urlSession(
    _ session: URLSession, didReceive challenge: URLAuthenticationChallenge,
    completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void
  ) {
    guard challenge.protectionSpace.authenticationMethod == NSURLAuthenticationMethodServerTrust,
      let trust = challenge.protectionSpace.serverTrust,
      let leaf = (SecTrustCopyCertificateChain(trust) as? [SecCertificate])?.first
    else {
      completionHandler(.cancelAuthenticationChallenge, nil)
      return
    }
    let hash = (SecCertificateCopyData(leaf) as Data).fingerprint
    lock.withLock { observed = hash }
    completionHandler(preview ? .cancelAuthenticationChallenge : .performDefaultHandling, nil)
  }
}

final class Station: SyncFolder {
  private let dest: Destination, base: URL, guardTLS: TLSGuard, session: URLSession
  private var paths = [String: String](), credentials = [String: String]()
  private let auth = "SYNO.API.Auth", list = "SYNO.FileStation.List",
    upload = "SYNO.FileStation.Upload", download = "SYNO.FileStation.Download",
    delete = "SYNO.FileStation.Delete"
  init(_ target: Destination, preview: Bool = false) throws {
    dest = target.cleanedEndpoint()
    base = try dest.endpoint()
    guardTLS = TLSGuard(preview: preview)
    let config = URLSessionConfiguration.ephemeral
    config.urlCredentialStorage = nil
    config.httpCookieStorage = nil
    config.urlCache = nil
    config.requestCachePolicy = .reloadIgnoringLocalCacheData
    config.timeoutIntervalForRequest = 30
    config.timeoutIntervalForResource = 120
    config.tlsMinimumSupportedProtocolVersion = .TLSv12
    session = URLSession(configuration: config, delegate: guardTLS, delegateQueue: nil)
  }
  func certificate() async throws -> String {
    defer { session.invalidateAndCancel() }
    do {
      _ = try await session.data(from: base)
    } catch {
      // Preview intentionally cancels the handshake after observing the leaf.
      if guardTLS.fingerprint.isEmpty {
        let failure = error as NSError
        throw SyncFailure(
          "Certificate retrieval failed (\(failure.code)). \(failure.localizedDescription)")
      }
    }
    let hash = guardTLS.fingerprint
    try checkedSync(
      !hash.isEmpty, "Could not retrieve the certificate. Check the address and port.")
    return hash
  }
  typealias Fields = [String: String]
  typealias JSON = [String: Any]
  private func raw(_ api: String, _ method: String, _ fields: Fields, _ file: (String, Data)? = nil)
    async throws -> Data
  {
    guard let path = paths[api] else { throw SyncFailure("Missing DSM endpoint.") }
    let params = [
      "api": api, "method": method,
      "version": api == auth ? "6" : api == "SYNO.API.Info" ? "1" : "2",
    ].merging(credentials) { a, _ in a }.merging(fields) { a, _ in a }
    let request = try DSMForm.request(base.appendingPathComponent(path), params, file)
    if !dest.pin.isEmpty {
      let transport = PinnedRequest()
      defer { withExtendedLifetime(transport) {} }
      return try await transport.send(request, to: dest)
    }
    let data: Data
    let response: URLResponse
    do { (data, response) = try await session.data(for: request) } catch {
      let failure = error as NSError
      throw SyncFailure("HTTPS failed (\(failure.code)). \(failure.localizedDescription)")
    }
    try checkedSync(
      (response as? HTTPURLResponse)?.statusCode == 200 && data.count <= Wire.limit,
      "Unexpected HTTPS response or file larger than 16 MiB.")
    return data
  }
  @discardableResult private func call(
    _ api: String, _ method: String, _ fields: Fields, _ file: (String, Data)? = nil
  ) async throws -> JSON {
    let data = try await raw(api, method, fields, file)
    let result = try JSONSerialization.jsonObject(with: data) as? JSON
    guard result?["success"] as? Bool == true else {
      let code = (result?["error"] as? JSON)?["code"] as? Int ?? -1
      if method == "login" && requiresNASSignIn(code) { throw LoginFailure(code: code) }
      switch code {
      case 101:
        throw SyncFailure("DSM could not read the API, version or method for \(method) (101).")
      case 106: throw SyncFailure("DSM session timed out (106). Start a new connection.")
      case 107:
        throw SyncFailure(
          "Another login interrupted the DSM session (107). Retry after closing other File Station sessions."
        )
      case 119:
        throw SyncFailure(
          "DSM did not recognize the session ID (119). Check that the address connects directly to DSM."
        )
      default: break
      }
      throw SyncFailure(
        "File Station \(method) failed (\(code)). Check the folder path and permissions.")
    }
    return result?["data"] as? JSON ?? [:]
  }
  struct LoginFailure: Error { let code: Int }
  func open(
    _ password: String, otp: String, device: String, enroll: Bool,
    progress: @MainActor (String) -> Void
  ) async throws -> String {
    try dest.validate()
    let apis = [auth, list, upload, download, delete]
    paths["SYNO.API.Info"] = "query.cgi"
    let info = try await call("SYNO.API.Info", "query", ["query": apis.joined(separator: ",")])
    for api in apis {
      let v = api == auth ? 6 : 2
      guard let desc = info[api] as? JSON, let path = desc["path"] as? String,
        path.range(of: "^[a-zA-Z0-9_-]+[.]cgi$", options: .regularExpression) != nil,
        let low = desc["minVersion"] as? Int, let high = desc["maxVersion"] as? Int, low <= v,
        v <= high
      else { throw SyncFailure("Unsupported DSM API " + api) }
      paths[api] = path
    }
    let login = DSMForm.login(
      user: dest.user, password: password, otp: otp, device: device, enroll: enroll)
    await progress("Signing in to DSM")
    let result = try await call(auth, "login", login)
    guard let sid = result["sid"] as? String, !sid.isEmpty else {
      throw SyncFailure("Missing DSM session.")
    }
    credentials["_sid"] = sid
    credentials["SynoToken"] = result["synotoken"] as? String
    return result["did"] as? String ?? ""
  }
  func close() async {
    if !credentials.isEmpty { _ = try? await call(auth, "logout", ["session": "FileStation"]) }
    credentials.removeAll()
    session.invalidateAndCancel()
  }
  private func json(_ obj: Any) throws -> String {
    String(
      decoding: try JSONSerialization.data(
        withJSONObject: obj, options: [.fragmentsAllowed, .withoutEscapingSlashes]), as: UTF8.self)
  }
  func names() async throws -> Set<String> {
    var result = Set<String>()
    var folders = [""]
    while let suffix = folders.popLast() {
      var offset = 0
      repeat {
        let data = try await call(
          list, "list",
          [
            "folder_path": try json(dest.folder + suffix), "limit": "100", "offset": String(offset),
            "sort_by": "name", "sort_direction": "asc",
          ])
        guard let total = data["total"] as? Int, (0...100000).contains(total),
          let items = data["files"] as? [JSON], (data["offset"] as? Int ?? offset) == offset
        else { throw SyncFailure("Incomplete NAS listing.") }
        for item in items {
          guard let name = item["name"] as? String, !name.contains("/"),
            let dir = item["isdir"] as? Bool
          else { throw SyncFailure("Invalid NAS listing.") }
          if suffix.isEmpty && !dir && name == metadata {
            throw SyncFailure("A file is blocking the Cuktech Metadata folder.")
          }
          if !dir && suffix.isEmpty && legacyHelper(name) {
            throw SyncFailure(
              "Sync this folder with Android beta 5 first to migrate older recordings and deletion history."
            )
          }
          if dir {
            if suffix.isEmpty && name == metadata { folders.append("/" + metadata) }
          } else if suffix.isEmpty ? !helper(name) : helper(name) {
            result.insert(name)
          }
        }
        offset += items.count
        if offset >= total { break }
        try checkedSync(!items.isEmpty)
      } while true
    }
    return result
  }
  private func folder(_ name: String) -> String {
    dest.folder + (helper(name) ? "/" + metadata : "")
  }
  private func path(_ name: String) throws -> String { try json([folder(name) + "/" + name]) }
  func fetch(_ name: String) async throws -> Data {
    try await raw(download, "download", ["path": try path(name), "mode": "download"])
  }
  func put(_ name: String, _ data: Data) async throws {
    var params = ["path":folder(name), "create_parents":helper(name) ? "true" : "false"]
    if name == revisionName { params["overwrite"] = "true" }
    try await call(upload, "upload", params, (name, data))
  }
  func remove(_ name: String) async throws {
    try await call(delete, "delete", ["path": try path(name), "recursive": "false"])
  }
  func test(progress: @MainActor (String) -> Void) async throws {
    await progress("Checking folder access")
    _ = try await names()
    let name = "cuktech-test-" + UUID().uuidString + ".txt"
    let bytes = Data(UUID().uuidString.utf8)
    await progress("Uploading the test file")
    try await put(name, bytes)
    do {
      await progress("Downloading and verifying the test file")
      let copy = try await fetch(name)
      try checkedSync(copy == bytes)
    } catch {
      try? await remove(name)
      throw error
    }
    await progress("Deleting the test file")
    try await remove(name)
  }
}
