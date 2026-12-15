import Foundation
import Security

struct Destination: Codable, Equatable {
  var ip = "", port = "5001", folder = "", user = "", pin = ""
  var identity: String { Data([ip, port, user, folder].joined(separator: "\n").utf8).fingerprint }
  func endpoint() throws -> URL {
    let parts = ip.split(separator: ".", omittingEmptySubsequences: false)
    guard parts.count == 4, parts.allSatisfy({ UInt8($0).map(String.init) == String($0) }),
      let number = UInt16(port), number > 0, String(number) == port,
      let url = URL(string: "https://\(ip):\(port)/webapi/")
    else { throw SyncFailure("Enter an IPv4 address and HTTPS port.") }
    return url
  }
  func validate() throws {
    _ = try endpoint()
    try checkedSync(
      !user.isEmpty && folder.hasPrefix("/")
        && folder.dropFirst().split(separator: "/", omittingEmptySubsequences: false).allSatisfy {
          !["", ".", ".."].contains($0)
        } && !folder.contains { "\\,\"[]*?".contains($0) || $0.isNewline },
      "Enter a DSM username and an existing shared folder path.")
    try checkedSync(
      pin.isEmpty || (pin.count == 64 && pin.allSatisfy { $0.isHexDigit }),
      "Check the SHA-256 fingerprint.")
  }
}

private final class TLSGuard: NSObject, URLSessionTaskDelegate, @unchecked Sendable {
  let pin: String, preview: Bool
  private let lock = NSLock()
  private var observed = ""
  var fingerprint: String { lock.withLock { observed } }
  init(_ pin: String, preview: Bool) {
    self.pin = pin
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
    if preview || (!pin.isEmpty && hash != pin) {
      completionHandler(.cancelAuthenticationChallenge, nil)
    } else if pin.isEmpty {
      completionHandler(.performDefaultHandling, nil)
    } else {
      completionHandler(.useCredential, URLCredential(trust: trust))
    }
  }
}

final class Station: SyncFolder {
  private let dest: Destination, base: URL, guardTLS: TLSGuard, session: URLSession
  private var paths = [String: String](), credentials = [String: String]()
  private let auth = "SYNO.API.Auth", list = "SYNO.FileStation.List",
    upload = "SYNO.FileStation.Upload", download = "SYNO.FileStation.Download",
    delete = "SYNO.FileStation.Delete"
  init(_ target: Destination, preview: Bool = false) throws {
    dest = target
    base = try target.endpoint()
    guardTLS = TLSGuard(target.pin, preview: preview)
    let config = URLSessionConfiguration.ephemeral
    config.urlCredentialStorage = nil
    config.httpCookieStorage = nil
    config.urlCache = nil
    config.timeoutIntervalForRequest = 30
    config.timeoutIntervalForResource = 120
    config.tlsMinimumSupportedProtocolVersion = .TLSv12
    session = URLSession(configuration: config, delegate: guardTLS, delegateQueue: nil)
  }
  func certificate() async throws -> String {
    defer { session.invalidateAndCancel() }
    _ = try? await session.data(from: base)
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
    var request = URLRequest(url: base.appendingPathComponent(path))
    request.httpMethod = "POST"
    let params = [
      "api": api, "method": method,
      "version": api == auth ? "6" : api == "SYNO.API.Info" ? "1" : "2",
    ].merging(credentials) { a, _ in a }.merging(fields) { a, _ in a }
    if let (name, data) = file {
      let boundary = UUID().uuidString
      var body = Data()
      func line(_ s: String) { body.append(contentsOf: (s + "\r\n").utf8) }
      for (key, val) in params {
        line("--" + boundary)
        line("Content-Disposition: form-data; name=\"\(key)\"")
        line("")
        line(val)
      }
      line("--" + boundary)
      line("Content-Disposition: form-data; name=\"file\"; filename=\"\(name)\"")
      line("Content-Type: application/octet-stream")
      line("")
      body.append(data)
      line("")
      line("--" + boundary + "--")
      request.httpBody = body
      request.setValue(
        "multipart/form-data; boundary=" + boundary, forHTTPHeaderField: "Content-Type")
    } else {
      func escape(_ s: String) -> String {
        s.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? ""
      }
      request.httpBody = Data(
        params.map { escape($0.key) + "=" + escape($0.value) }.joined(separator: "&").utf8)
      request.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
    }
    let data: Data
    let response: URLResponse
    do { (data, response) = try await session.data(for: request) } catch {
      if !dest.pin.isEmpty && !guardTLS.fingerprint.isEmpty && guardTLS.fingerprint != dest.pin {
        throw SyncFailure("NAS certificate changed. Verify it before reconnecting.")
      }
      throw SyncFailure("Could not reach DSM securely. Check the connection and certificate.")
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
      if method == "login" { throw LoginFailure(code: code) }
      if [106, 107, 119].contains(code) {
        throw SyncFailure("DSM session expired (\(code)). Retry sync.")
      }
      throw SyncFailure(
        "File Station \(method) failed (\(code)). Check the folder path and permissions.")
    }
    return result?["data"] as? JSON ?? [:]
  }
  struct LoginFailure: Error { let code: Int }
  func open(_ password: String, otp: String, device: String, enroll: Bool) async throws -> String {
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
    var login = [
      "account": dest.user, "passwd": password, "session": "FileStation", "format": "sid",
      "enable_syno_token": "yes",
    ]
    if device.isEmpty {
      login["otp_code"] = otp
      if enroll { login["enable_device_token"] = "yes" }
    } else {
      login["device_id"] = device
    }
    if enroll || !device.isEmpty { login["device_name"] = "Cuktech Mac" }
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
    try await call(
      upload, "upload", ["path": folder(name), "create_parents": helper(name) ? "true" : "false"],
      (name, data))
  }
  func remove(_ name: String) async throws {
    try await call(delete, "delete", ["path": try path(name), "recursive": "false"])
  }
  func test() async throws {
    _ = try await names()
    let name = "cuktech-test-" + UUID().uuidString + ".txt"
    let bytes = Data(UUID().uuidString.utf8)
    try await put(name, bytes)
    do {
      let copy = try await fetch(name)
      try checkedSync(copy == bytes)
    } catch {
      try? await remove(name)
      throw error
    }
    try await remove(name)
  }
}
