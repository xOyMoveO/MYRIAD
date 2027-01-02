"""Original heliostat engravings, one 4x4 straight-alpha sheet. Keep the ordering in SkyEffects."""
from math import cos, sin, tau, pi
from pathlib import Path
from random import Random
from PIL import Image, ImageDraw, ImageFilter

OUT = Path(__file__).resolve().parents[3]/"src/main/resources/assets/myriad/textures/environment/sky_helios.png"
N = 512
atlas = Image.new("RGBA", (4*N, 4*N))
gold, ivory, jade, blue = "#ffa943", "#fff6cc", "#6ffff4", "#1599bc"
bronze, pearl, ink = "#bb6532", "#fffffa", "#112748"
rng = Random(66)


def polar(a, r, off=0):
    return 256+r*cos(a)-off*sin(a), 256+r*sin(a)+off*cos(a)


def jewel(a, r, length, width, color, inner=None):
    draw.polygon([polar(a,r-length), polar(a,r,width), polar(a,r+length), polar(a,r,-width)],color)
    if inner:
        jewel(a,r,length*.63,width*.53,inner)


def circle(r, color, w=2, start=0, end=360):
    draw.arc((256-r,256-r,256+r,256+r),start,end,color,w)


def astrolabe(teeth, sub, tint, rim, radius=226):
    circle(radius,rim,3)
    circle(radius-9,tint,5)
    circle(radius-37,rim)
    for i in range(teeth*sub):
        a=tau*i/(teeth*sub)
        if i%sub:
            draw.line([polar(a,radius-16),polar(a,radius-(32 if i%2 else 24))],rim,3)
            continue
        jewel(a,radius-24,33,13,tint,rim)
        jewel(a,radius-24,12,5,ink,rim)
        d=360*i/(teeth*sub)
        circle(radius-47,tint,4,d+4,d+360/teeth-4)
        for sign in (-1,1):
            draw.line([polar(a,radius-51,sign*5),polar(a,radius-74,sign*18),
                       polar(a,radius-49,sign*26)],rim,3)


def wings(y, scale):
    for s in (-1,1):
        for i in range(6):
            x=223-19*i
            h=-115+35*i
            def path(points,color):
                draw.polygon([(256+s*scale*px,y+scale*py) for px,py in points],color)
            path([(36,h*.52),(x-60,h+10),(x,h-42),(x-20,h+5),(x-52,h+26),(45,h*.52+11)],gold)
            path([(55,h*.52+1),(x-57,h+14),(x-6,h-33),(x-37,h+11),(x-53,h+20)],ivory)
            path([(60,h*.52+15),(x-48,h+28),(x-12,h+8),(x-43,h+34)],jade)
    draw.polygon([(256,y-102*scale),(300,y),(256,y+128*scale),(212,y)],gold)
    draw.polygon([(256,y-80*scale),(291,y),(256,y+96*scale),(221,y)],ink)
    draw.polygon([(256,y-62*scale),(280,y),(256,y+65*scale),(232,y)],jade)
    draw.polygon([(256,y-62*scale),(256,y+41*scale),(232,y)],pearl)


def paint(i):
    if i==0:
        astrolabe(12,12,gold,ivory)
        for k in range(6):
            a=k*tau/6
            draw.line([polar(a-.37,151),polar(a,119),polar(a+.37,151)],jade,3)
            jewel(a,121,22,8,blue,pearl)
        circle(106,gold)
    elif i==1:
        wings(266,1)
    elif i==2:
        for k in range(16):
            a=k*tau/16
            h=234 if k%4==0 else 117 if k%2==0 else 55
            jewel(a,h*.48,h*.52,14 if k%2==0 else 7,ivory,pearl)
        circle(44,pearl,3)
    elif i==3:
        for j in range(100):
            x=rng.randrange(28,470)
            t=rng.randrange(70,485)
            b=rng.randrange(12,t-30)
            w=rng.choice([1,3,6,13,19])
            draw.polygon([(x,b),(x+w,b+26),(x+w,t-10),(x,t)],
                         (26,169,229,96) if w>6 else rng.choice([jade,pearl,blue]))
    elif i in (4,5,6):
        # Warden circle, annulus (safe inner two thirds) and positive-Z half disc.
        start=158 if i==5 else 25
        for r in range(start,233):
            circle(r,(255,60,14,45+int(110*(r/233)**5)),2,0,180 if i==6 else 360)
        for k in range(12 if i==6 else 24):
            a=(k+.5)*tau/24
            for j in range(2):
                r=219-j*17
                draw.line([polar(a,r,-15),polar(a,r-12),polar(a,r,15)],ivory if j==0 else gold,5)
        circle(234,ivory,4,0,180 if i==6 else 360)
        if i==5:
            circle(161,gold,4)
    elif i==7:
        for s in (-1,1):
            for j in range(18):
                y=28+j*25
                draw.line([(256+s*216,y),(256+s*156,y+10),(256+s*80,y)],ivory,5)
            draw.line([(256+s*230,26),(256+s*230,486)],gold,9)
        draw.rectangle((242,26,270,486),ivory)
    elif i==8:
        draw.rounded_rectangle((16,20,496,492),40,ink,gold,6)
        draw.rounded_rectangle((26,30,486,482),32,None,jade,2)
        for j in range(120):
            x,y=rng.randrange(45,468),rng.randrange(41,470)
            draw.rectangle((x,y,x+2,y+2),ivory)
        astrolabe(12,8,bronze,gold,206)
        wings(234,.92)
        for s in (-1,1):
            for k in range(10):
                x=256+s*(k*19+9)
                y=402+int(18*sin(k*1.5))
                draw.rectangle((x-7,y-30,x+7,435),blue,ivory,2)
                draw.polygon([(x-9,y-30),(x,y-60),(x+9,y-30)],gold)
                for j in range(3):
                    draw.rectangle((x-2,y-22+j*12,x+2,y-18+j*12),pearl)
    elif i==9:
        for k in range(10):
            x=73+33*k
            y=348-19*k
            draw.polygon([(x,y),(x+40,y-26),(x+100,y-115),(x+42,y-84)],ivory)
            draw.polygon([(x,y+4),(x+36,y-16),(x+36,y+53),(x+14,y+73)],jade)
        draw.line([(29,390),(400,165),(472,76)],gold,9)
    elif i==10:
        for j in range(81):
            a=rng.random()*tau
            r=rng.uniform(72,210)
            jewel(a,r,rng.uniform(7,min(72,238-r)),rng.uniform(1,6),rng.choice([pearl,gold,jade]))
        circle(85,ivory,5)
        circle(79,jade,2)
    elif i==11:
        for k in range(6):
            for j in range(36):
                a=k*60+j
                circle(199+j,ivory if j<10 else jade,2+j//3,a,a+2)
                circle(181+j,gold,4,a+1,a+2)
    elif i==12:
        for j in range(33):
            x=rng.uniform(31,481)
            h=rng.uniform(35,410)
            w=rng.uniform(1,7)
            draw.polygon([(x,485),(x+w,480),(x,485-h),(x-w,440)],rng.choice([gold,pearl,jade]))
        draw.line([(256,480),(256,21)],pearl,7)
    elif i==13:
        for j in range(6):
            x=65+j*73
            draw.polygon([(x-37,198),(x+22,256),(x-37,314),(x-19,265),(x-97 if j else 24,256),(x-19,247)],jade)
            draw.line([(x-37,198),(x+22,256),(x-37,314)],ivory,6)
    elif i==14:
        for s in (-1,1):
            draw.line([(x,256+s*82*sin((x-36)*pi/440)) for x in range(36,477)],ivory,12)
        circle(75,gold,10)
        circle(58,jade,4)
        jewel(pi/2,0,136,37,gold,pearl)
        for k in range(12):
            jewel(k*tau/12,164,42,6,ivory)
    elif i==15:
        astrolabe(8,8,blue,jade)
        for k in range(8):
            a=k*tau/8
            draw.line([polar(a,156),polar(a+pi/2,156)],ivory,3)
            jewel(a,130,34,9,jade,ivory)


for i in range(16):
    layer=Image.new("RGBA",(N,N))
    draw=ImageDraw.Draw(layer)
    paint(i)
    bloom=Image.new("RGBA",layer.size,(72,219,255) if i in (3,13,15) else (255,82,13) if 4<=i<=7 else (255,174,43))
    bloom.putalpha(layer.getchannel("A").filter(ImageFilter.GaussianBlur(6)).point(lambda v: v*.9))
    layer=Image.alpha_composite(bloom,layer)
    layer.putalpha(layer.getchannel("A").point(lambda v: v if v>=5 else 0))
    x,y,u,v=layer.getbbox()
    assert min(x,y,N-u,N-v)>=2, (i,x,y,u,v)
    atlas.paste(layer,(N*(i%4),N*(i//4)))
OUT.parent.mkdir(parents=True,exist_ok=True)
atlas.save(OUT)
