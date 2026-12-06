import re, sys, json
rfc, out = sys.argv[1], sys.argv[2]
def clean(path):
    keep=[]
    for line in open(path).read().replace('\f','\n').split('\n'):
        if re.search(r'\[Page \d+\]', line) or re.match(r'^RFC \d+ ', line): continue
        keep.append(line)
    return '\n'.join(keep)
def values(text):
    found={}
    for m in re.finditer(r'^\s*([A-Za-z_]+) =((?:[ \n]+[0-9A-F]+(?=\s))+)\s*$', text, re.M):
        found.setdefault(m.group(1), re.sub(r'\s','',m.group(2)))
    return found
t=clean(rfc+'/rfc5639.txt')
curves={}
for bits in (160,192,224,256,320,384,512):
    i=t.index('Curve-ID: brainpoolP%dr1'%bits); j=t.index('#Twisted curve', i)
    v=values(t[i:j]); assert set('pABxyq')<=set(v), (bits, v.keys())
    for k in 'pABxyq': assert len(v[k])==bits//4, (bits,k,len(v[k]))
    curves[bits]={k:v[k] for k in 'pABxyq'}
vectors=[]
t=clean(rfc+'/rfc7027.txt')
for bits in (256,384,512):
    i=t.index('Curve brainpoolP%dr1'%bits, t.index('Appendix A.  Test Vectors', 3000)); j=t.find('Curve brainpoolP', i+10); j=len(t) if j<0 else j
    v=values(t[i:j]); vectors.append(('RFC 7027', bits, v))
t=clean(rfc+'/rfc6932.txt')
for bits in (224,256,384,512):
    i=t.rindex('Test Vector for brainpoolP%dr1'%bits); j=t.find('Test Vector for brainpoolP', i+10); j=len(t) if j<0 else j
    v=values(t[i:j]); vectors.append(('RFC 6932', bits, v))
names=['dA','x_qA','y_qA','dB','x_qB','y_qB','x_Z','y_Z']
for src,bits,v in vectors:
    assert all(n in v and len(v[n])==bits//4 for n in names),(src,bits,{k:len(x) for k,x in v.items()})
# independent arithmetic: affine, no shared code with the Go package
def inv(x,p): return pow(x,-1,p)
def add(P,Q,a,p):
    if P is None: return Q
    if Q is None: return P
    if P[0]==Q[0]:
        if (P[1]+Q[1])%p==0: return None
        l=(3*P[0]*P[0]+a)*inv(2*P[1],p)%p
    else: l=(Q[1]-P[1])*inv(Q[0]-P[0],p)%p
    x=(l*l-P[0]-Q[0])%p; return (x,(l*(P[0]-x)-P[1])%p)
def mul(k,P,a,p):
    R=None
    while k:
        if k&1: R=add(R,P,a,p)
        P=add(P,P,a,p); k>>=1
    return R
import hashlib
computed=[]
for bits,c in curves.items():
    p,a,b,x,y,q=(int(c[k],16) for k in 'pABxyq')
    G=(x,y); assert (y*y-(x**3+a*x+b))%p==0; assert mul(q,G,a,p) is None
    def h(tag): return int.from_bytes(hashlib.sha512(('brainpoolP%dr1 %s'%(bits,tag)).encode()).digest(),'big')%(q-1)+1
    dA,dB=h('A'),h('B'); qA,qB=mul(dA,G,a,p),mul(dB,G,a,p); Z=mul(dA,qB,a,p); assert Z==mul(dB,qA,a,p)
    f=lambda n: '%0*X'%(bits//4,n)
    computed.append((bits,dict(zip(names,map(f,[dA,qA[0],qA[1],dB,qB[0],qB[1],Z[0],Z[1]])))))
# the published vectors hold under the independent arithmetic too
for src,bits,v in vectors:
    c=curves[bits]; p,a,x,y=(int(c[k],16) for k in 'pAxy'); n=lambda k:int(v[k],16)
    assert mul(n('dA'),(x,y),a,p)==(n('x_qA'),n('y_qA')) and mul(n('dA'),(n('x_qB'),n('y_qB')),a,p)==(n('x_Z'),n('y_Z')),(src,bits)
L=['// Code generated from the text of RFC 5639; DO NOT EDIT.','','package brainpool','','// The domain parameters of RFC 5639, section 3: p, A, B, x, y, q.','var rfc5639 = map[int][6]string{']
for bits,c in curves.items():
    L.append('\t%d: {'%bits); L+=['\t\t"%s",'%c[k] for k in 'pABxyq']; L.append('\t},')
L.append('}')
open(out+'/parameters.go','w').write('\n'.join(L)+'\n')
L=['// Code generated from the text of RFC 7027 and RFC 6932; DO NOT EDIT.','','package brainpool','','type agreement struct {','\tsource string','\tbits   int','\tdA, xA, yA, dB, xB, yB, xZ, yZ string','}','','// published holds the key agreement test vectors of RFC 7027, appendix A,','// and RFC 6932, appendix A. computed holds vectors for every curve made','// with a separate affine implementation, for the sizes without a published one.','var published = []agreement{']
def row(src,bits,v): return '\t{"%s", %d,\n'%(src,bits)+''.join('\t\t"%s",\n'%v[n] for n in names)+'\t},'
L+=[row(s,b,v) for s,b,v in vectors]; L+=['}','','var computed = []agreement{']
L+=[row('independent affine arithmetic',b,v) for b,v in computed]; L.append('}')
open(out+'/vectors_test.go','w').write('\n'.join(L)+'\n')
print('curves',len(curves),'published',len(vectors),'computed',len(computed))
