import sys, math, random
from PIL import Image, ImageDraw, ImageFont, ImageFilter
D=sys.argv[1]
FONT=f"{D}/pinyon.ttf"

def parchment(size, rounded):
    s=size
    img=Image.new("RGBA",(s,s),(0,0,0,0))
    base=Image.new("RGBA",(s,s),(232,212,166,255))
    # soft radial shading + fibres, like old paper
    px=base.load(); rnd=random.Random(3)
    for y in range(s):
        for x in range(s):
            dx=(x-s*0.45)/s; dy=(y-s*0.4)/s
            d=math.sqrt(dx*dx+dy*dy)
            k=1-0.28*d*d - rnd.random()*0.03
            r,g,b,a=px[x,y]; px[x,y]=(int(r*k),int(g*k),int(b*k*0.98),255)
    # faint coffee-ring stain, bottom right
    stain=Image.new("RGBA",(s,s),(0,0,0,0)); sd=ImageDraw.Draw(stain)
    cx,cy,rr=s*0.74,s*0.76,s*0.17
    sd.ellipse([cx-rr,cy-rr,cx+rr,cy+rr],outline=(120,72,30,34),width=max(1,s//90))
    sd.ellipse([cx-rr*0.94,cy-rr*0.92,cx+rr*0.96,cy+rr*0.95],outline=(120,72,30,18),width=max(1,s//200))
    stain=stain.filter(ImageFilter.GaussianBlur(s/400))
    base=Image.alpha_composite(base,stain)
    if rounded:
        m=Image.new("L",(s,s),0); ImageDraw.Draw(m).rounded_rectangle([0,0,s-1,s-1],radius=int(s*0.22),fill=255)
        img.paste(base,(0,0),m); return img
    return base

def glyph(img, scale=1.0, cx=0.5, cy=0.5):
    s=img.size[0]; d=ImageDraw.Draw(img)
    f=ImageFont.truetype(FONT,int(s*0.50*scale))
    bb=d.textbbox((0,0),"W",font=f)
    w,h=bb[2]-bb[0],bb[3]-bb[1]
    x=s*cx-w/2-bb[0]; y=s*cy-h/2-bb[1]-s*0.03*scale
    d.text((x,y),"W",font=f,fill=(36,22,12,255))
    # swash under the letter, with two dots (the edict mark)
    sw=s*0.50*scale; y0=s*cy+h*0.44
    pts=[]
    for i in range(41):
        t=i/40; px_=s*cx-sw/2+sw*t; py_=y0+math.sin(t*math.pi)*s*0.012*scale - t*s*0.02*scale
        pts.append((px_,py_))
    d.line(pts,fill=(36,22,12,255),width=max(2,int(s*0.012*scale)),joint="curve")
    r=s*0.012*scale
    for k,(ox,oy) in enumerate([(0.06,-0.004),(0.105,-0.016)]):
        ex=s*cx+sw/2+s*ox*scale; ey=y0-s*0.02*scale+s*oy*scale
        d.ellipse([ex-r,ey-r,ex+r,ey+r],fill=(36,22,12,255))
    return img

# desktop / generic icon (rounded)
big=glyph(parchment(1024,True))
big.save(f"{D}/icon-1024.png")
big.resize((512,512),Image.LANCZOS).save(f"{D}/icon.png")
big.save(f"{D}/write.ico",sizes=[(16,16),(24,24),(32,32),(48,48),(64,64),(128,128),(256,256)])
# Android adaptive icon: full-bleed background + foreground inside the 66% safe zone (432 px canvas at xxxhdpi)
bg=parchment(432,False); bg.save(f"{D}/ic_launcher_background.png")
fg=Image.new("RGBA",(432,432),(0,0,0,0)); glyph(fg,scale=0.86); fg.save(f"{D}/ic_launcher_foreground.png")
leg=glyph(parchment(192,True)); leg.save(f"{D}/ic_launcher_legacy.png")
# Android 13+ themed icons (Material You): the W alone, its hairlines thickened so they survive at home-screen size,
# centred to fit the 66dp safe circle. The launcher tints it with the wallpaper's colours.
import math
from PIL import ImageFilter
a=fg.split()[3].resize((432*4,432*4),Image.LANCZOS).filter(ImageFilter.MaxFilter(13)).filter(ImageFilter.GaussianBlur(2))
a=a.point(lambda v: 255 if v>110 else int(v*255/110)); g=a.crop(a.getbbox())
k=(2*132*4*0.86)/math.hypot(*g.size); g=g.resize((int(g.width*k),int(g.height*k)),Image.LANCZOS)
can=Image.new("L",(432*4,432*4),0); can.paste(g,((432*4-g.width)//2,(432*4-g.height)//2))
mono=Image.new("RGBA",(432,432),(255,255,255,255)); mono.putalpha(can.resize((432,432),Image.LANCZOS)); mono.save(f"{D}/ic_launcher_monochrome.png")
print("ok")
