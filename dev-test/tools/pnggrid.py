import sys
sys.path.insert(0, 'dev-test/tools')
from pngdiff import read_png

a=read_png(sys.argv[1]); b=read_png(sys.argv[2])
w,h,bpp,pa=a; _,_,_,pb=b
G=40
cols=(w+G-1)//G; rows=(h+G-1)//G
grid=[[0]*cols for _ in range(rows)]
for y in range(h):
    for x in range(w):
        i=(y*w+x)*bpp
        if abs(pa[i]-pb[i])+abs(pa[i+1]-pb[i+1])+abs(pa[i+2]-pb[i+2])>24:
            grid[y//G][x//G]+=1
for r in range(rows):
    print("%3d "%(r*G) + " ".join(("%4d"%grid[r][c]) if grid[r][c] else "   ." for c in range(cols)))
