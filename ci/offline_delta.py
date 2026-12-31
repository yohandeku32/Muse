import pathlib,json,hashlib,zlib,base64,sys
src,out=[pathlib.Path(p).read_bytes() for p in sys.argv[1:]]
def pack(d):return base64.b64encode(zlib.compress(d,9)).decode()
index={src[i:i+48]:i for i in range(0,len(src)-48,48)}
i=start=0
parts=[]
while i<len(out)-48:
 j=index.get(out[i:i+48])
 if j is None:
  i+=1
  continue
 if i>start:parts.append(pack(out[start:i]))
 lo,hi=48,min(len(src)-j,len(out)-i)+1
 while hi>lo+1:
  n=(lo+hi)//2
  if src[j:j+n]==out[i:i+n]:lo=n
  else:hi=n
 parts.append([j,j+lo])
 i+=lo
 start=i
if start<len(out):parts.append(pack(out[start:]))
print(json.dumps(dict(before=hashlib.sha256(src).hexdigest(),after=hashlib.sha256(out).hexdigest(),parts=parts)))