import sys
sys.path.insert(0,'dev-test/tools')
from pngdiff import read_png
names=["mode_off","mode_outline","mode_trueview","mode_xray","xray_off_again"]
data={}
for n in names:
    w,h,bpp,px=read_png("dev-test/run-world/screenshots/bs_world_%s.png"%n)
    data[n]=(w,h,bpp,px)
# region x 0..120, y 240..280: sample color histogram-ish: mean per image and distinct bright colors
for n in names:
    w,h,bpp,px=data[n]
    cols={}
    for y in range(240,280):
        for x in range(0,120):
            i=(y*w+x)*bpp
            r,g,b=px[i],px[i+1],px[i+2]
            k=(r//32,g//32,b//32)
            cols[k]=cols.get(k,0)+1
    top=sorted(cols.items(), key=lambda kv:-kv[1])[:6]
    print(n, top)
