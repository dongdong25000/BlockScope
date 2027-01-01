import sys, zlib, struct

def read_png(path):
    with open(path,'rb') as f: data=f.read()
    assert data[:8]==b'\x89PNG\r\n\x1a\n'
    pos=8; idat=b''; w=h=bd=ct=None
    while pos < len(data):
        ln,=struct.unpack('>I',data[pos:pos+4]); typ=data[pos+4:pos+8]; chunk=data[pos+8:pos+8+ln]; pos+=12+ln
        if typ==b'IHDR':
            w,h,bd,ct,_,_,il=struct.unpack('>IIBBBBB',chunk)
        elif typ==b'IDAT': idat+=chunk
        elif typ==b'IEND': break
    raw=zlib.decompress(idat)
    ch={0:1,2:3,3:1,4:2,6:4}[ct]
    bpp=ch*bd//8
    stride=w*bpp
    out=bytearray(h*stride)
    prev=bytearray(stride)
    p=0
    for y in range(h):
        ft=raw[p]; p+=1
        line=bytearray(raw[p:p+stride]); p+=stride
        if ft==1:
            for i in range(bpp,stride): line[i]=(line[i]+line[i-bpp])&255
        elif ft==2:
            for i in range(stride): line[i]=(line[i]+prev[i])&255
        elif ft==3:
            for i in range(stride):
                a=line[i-bpp] if i>=bpp else 0
                line[i]=(line[i]+((a+prev[i])>>1))&255
        elif ft==4:
            for i in range(stride):
                a=line[i-bpp] if i>=bpp else 0
                b=prev[i]; c=prev[i-bpp] if i>=bpp else 0
                pa=abs(b-c); pb=abs(a-c); pc=abs(a+b-2*c)
                pr=a if (pa<=pb and pa<=pc) else (b if pb<=pc else c)
                line[i]=(line[i]+pr)&255
        out[y*stride:(y+1)*stride]=line
        prev=line
    return w,h,bpp,out

def diff(p1,p2):
    w1,h1,b1,a=read_png(p1)
    w2,h2,b2,b=read_png(p2)
    assert (w1,h1,b1)==(w2,h2,b2)
    n=0; minx=w1; maxx=-1; miny=h1; maxy=-1
    for y in range(h1):
        row1=y*w1*b1; row2=y*w1*b1
        for x in range(w1):
            i=row1+x*b1; j=row2+x*b1
            if abs(a[i]-b[j])+abs(a[i+1]-b[j+1])+abs(a[i+2]-b[j+2])>24:
                n+=1
                if x<minx: minx=x
                if x>maxx: maxx=x
                if y<miny: miny=y
                if y>maxy: maxy=y
    print("%s vs %s: %dx%d diffpx=%d bbox=(%d,%d)-(%d,%d)"%(p1.split('/')[-1],p2.split('/')[-1],w1,h1,n,minx,miny,maxx,maxy))

if __name__=='__main__':
    base=sys.argv[1]
    for other in sys.argv[2:]:
        diff(base,other)
