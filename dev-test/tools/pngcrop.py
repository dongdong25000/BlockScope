import sys, zlib, struct
sys.path.insert(0,'dev-test/tools')
from pngdiff import read_png
def write_png(path,w,h,rgb):
    raw=b''.join(b'\x00'+bytes(rgb[y*w*3:(y+1)*w*3]) for y in range(h))
    def chunk(t,d):
        return struct.pack('>I',len(d))+t+d+struct.pack('>I',zlib.crc32(t+d)&0xffffffff)
    with open(path,'wb') as f:
        f.write(b'\x89PNG\r\n\x1a\n'+chunk(b'IHDR',struct.pack('>IIBBBBB',w,h,8,2,0,0,0))+chunk(b'IDAT',zlib.compress(raw,6))+chunk(b'IEND',b''))
src,dst,x0,y0,cw,ch,scale=sys.argv[1],sys.argv[2],*map(int,sys.argv[3:8])
w,h,bpp,px=read_png(src)
out=bytearray(cw*scale*ch*scale*3)
for y in range(ch):
    for x in range(cw):
        i=((y0+y)*w+(x0+x))*bpp
        rgb=(px[i],px[i+1],px[i+2])
        for dy in range(scale):
            for dx in range(scale):
                o=(((y*scale+dy)*cw*scale)+(x*scale+dx))*3
                out[o:o+3]=bytes(rgb)
write_png(dst,cw*scale,ch*scale,out)
