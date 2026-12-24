from pathlib import Path
import zipfile, plistlib, hashlib, struct
from struct import unpack_from as u
import sys, subprocess, tempfile
if not __debug__:
    raise RuntimeError("Release checks require Python assertions")
here = Path(__file__).resolve().parent
cert = here / "release.crt"
z=zipfile.ZipFile(sys.argv[1])
assert z.testzip()==None and all(name.startswith('Cuktech.app/') for name in z.namelist())
root='Cuktech.app/Contents/'
exe=root+'MacOS/Cuktech'
f=z.read(exe)
assert z.getinfo(exe).external_attr>>16&0o111
info=plistlib.loads(z.read(root+'Info.plist'))
if len(sys.argv) == 3:
    assert info["CFBundleShortVersionString"] == sys.argv[2], "Unexpected app version"
assert info['LSMinimumSystemVersion']=='27.2.1' and info['NSBluetoothAlwaysUsageDescription']
assert u('<II',f)==(0xfeedfacf,0x0100000c)
i=32
versions=[]
deps=[]
for _ in range(u('<I',f,16)[0]):
 c,n=u('<II',f,i)
 if c==50: versions.append(u('<III',f,i+8))
 if c==29: off=u('<I',f,i+8)[0]
 if c in (12,0x80000018):deps.append(f[i+u('<I',f,i+8)[0]:i+n].split(b'\0')[0].decode())
 i+=n

assert versions==[(1,(27<<16)+513,(27<<16))]
assert all('SwiftUICore.framework' not in d and d.startswith(('/System/Library/','/usr/lib/','@rpath/libswift')) for d in deps)
s=f[off:]
blobs={}
for i in range(u('>I',s,8)[0]):
 slot,o=u('>II',s,12+8*i)
 blobs[slot]=s[o:o+u('>I',s,o+4)[0]]
d=blobs[0]
magic,size,ver,flags,h,idpos,sp,k,limit=u('>9I',d)
assert not flags&2 and limit==off and d[36:38]==bytes([32,2])
page=1<<d[39]
def check(i,data):assert hashlib.sha256(data).digest()==d[h+i*32:h+i*32+32]
for i in range(k):check(i,f[i*page:min(limit,(i+1)*page)])
check(-1,z.read(root+'Info.plist'))
check(-2,blobs[2])
resources=z.read(root+'_CodeSignature/CodeResources')
check(-3,resources)
check(-5,blobs[5])
assert plistlib.loads(blobs[5][8:])==plistlib.loads((here.parent/'Cuktech.entitlements').read_bytes())
# Without the compiled icon stack macOS may place the legacy icon in a white tile.
assert info.get('CFBundleIconName') == 'Cuktech', "Missing native Cuktech icon"
assert info.get('CFBundleIconFile') in ('Cuktech', 'Cuktech.icns')
sealed = plistlib.loads(resources)['files2']
for asset in ('Resources/Cuktech.icns', 'Resources/Assets.car'):
    payload = z.read(root + asset)
    assert payload.startswith(b'icns' if asset.endswith('.icns') else b'BOMStore'), asset
    assert sealed[asset]['hash2'] == hashlib.sha256(payload).digest(), asset
print('All checks passed',k,sp)

# Apple's requirement bytecode uses the SHA-1 leaf/root fingerprint for
# certificate equality. Verify the actual CMS signer against the full cert too.
bundle = b"local.current.CableMonitor"
assert info["CFBundleIdentifier"].encode() == bundle
assert d[idpos:].split(bytes(1), 1)[0] == bundle
der = subprocess.check_output(["openssl","x509","-in",str(cert),"-outform","DER"])
def words(*values):
    return struct.pack(">" + "I"*len(values), *values)
def field(data):
    return words(len(data)) + data + bytes(-len(data)%4)
expr = words(1,6,2) + field(bundle) + words(4,0xffffffff) + field(hashlib.sha1(der).digest())
req = words(0xfade0c00,8+len(expr)) + expr
assert blobs[2] == words(0xfade0c01,20+len(req),1,3,20) + req, "Designated requirement changed"
with tempfile.TemporaryDirectory() as tmp:
    cd = Path(tmp)/"directory"
    cd.write_bytes(d)
    subprocess.run(["openssl","cms","-verify","-inform","DER","-binary",
                    "-content",str(cd),"-nointern","-certfile",str(cert),"-noverify"],
                   input=blobs[0x10000][8:], stdout=subprocess.DEVNULL, check=True)
print("Verified Cuktech release signer", hashlib.sha256(der).hexdigest())
