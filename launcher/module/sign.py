import zipfile,hashlib,base64,subprocess,sys
src,dst=sys.argv[1],sys.argv[2]
h=lambda b:base64.b64encode(hashlib.sha256(b).digest()).decode()
z=zipfile.ZipFile(src); files={n:z.read(n) for n in z.namelist()}
head=b'Manifest-Version: 1.0\r\n\r\n'
sec={n:f'Name: {n}\r\nSHA-256-Digest: {h(d)}\r\n\r\n'.encode() for n,d in files.items()}
mf=head+b''.join(sec.values())
sf=f'Signature-Version: 1.0\r\nSHA-256-Digest-Manifest: {h(mf)}\r\n\r\n'.encode()+b''.join(f'Name: {n}\r\nSHA-256-Digest: {h(s)}\r\n\r\n'.encode() for n,s in sec.items())
open('key/CERT.SF','wb').write(sf)
subprocess.run('openssl smime -sign -noattr -binary -md sha256 -outform DER -in key/CERT.SF -signer key/cert.pem -inkey key/key.pem -out key/CERT.RSA'.split(),check=True)
o=zipfile.ZipFile(dst,'w')
for i in z.infolist(): o.writestr(i,files[i.filename])
for n,d in (('META-INF/MANIFEST.MF',mf),('META-INF/CERT.SF',sf),('META-INF/CERT.RSA',open('key/CERT.RSA','rb').read())): o.writestr(n,d,zipfile.ZIP_DEFLATED)
