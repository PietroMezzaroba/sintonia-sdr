#!/usr/bin/env python3
"""More IQ files with known content (1 MS/s unsigned 8 bit): RTTY, PSK31, SSTV, made from the modes' definitions.
make_signals2.py <output dir>"""
import sys, os
import numpy as np
from math import pi
FS = 1_000_000; out = sys.argv[1]; os.makedirs(out, exist_ok=True); rng = np.random.default_rng(3)
def save(name, sig, offset, noise=.02):
    with open(f'{out}/{name}.cu8', 'wb') as f:
        for i in range(0, len(sig), FS):
            s = sig[i:i+FS]; t = (i+np.arange(len(s)))/FS
            x = s*np.exp(2j*pi*offset*t)+noise*(rng.normal(size=len(s))+1j*rng.normal(size=len(s)))
            iq = np.empty(2*len(s), np.uint8); iq[0::2] = np.clip(x.real*127.5+127.5, 0, 255); iq[1::2] = np.clip(x.imag*127.5+127.5, 0, 255); f.write(iq.tobytes())
    print(name, len(sig)/FS, 's')
def tones(runs):
    """[(Hz, seconds)] with continuous phase and no accumulated rounding"""
    ends = np.round(np.cumsum([d for _, d in runs])*FS).astype(int); f = np.empty(ends[-1], np.float32); a = 0
    for (hz, _), b in zip(runs, ends): f[a:b] = hz; a = b
    return np.exp(2j*pi*np.cumsum(f, dtype=np.float64)/FS)
# ---- RTTY: ITA2, 1 start, 5 data (LSB first), 1.5 stop; carrier frequencies around the channel
L = {' ':4,'A':3,'B':25,'C':14,'D':9,'E':1,'F':13,'G':26,'H':20,'I':6,'J':11,'K':15,'L':18,'M':28,'N':12,'O':24,'P':22,'Q':23,'R':10,'S':5,'T':16,'U':7,'V':30,'W':19,'X':29,'Y':21,'Z':17}
def rtty(text, baud, shift, mark_high):
    m = shift/2 if mark_high else -shift/2; b = 1/baud; runs = [(m, 1.0)]
    for c in [31]+[L[x] for x in text]:
        runs += [(-m, b)]+[(m if c >> i & 1 else -m, b) for i in range(5)]+[(m, 1.5*b)]
    return tones(runs+[(m, .5)])
TEXT = 'PROVA DI RICEZIONE RTTY METEO MARE CALMO VENTO DA NORD'
save('rtty_mark_high', .4*rtty(TEXT, 45.45, 170, True), 100_000)
save('rtty50_mark_high', .4*rtty(TEXT, 50, 450, True), 100_000)
save('rtty50_mark_low', .4*rtty(TEXT, 50, 450, False), 100_000)
# ---- PSK31: varicode, 31.25 baud, a 0 reverses the phase
V = {' ':'1','e':'11','t':'101','o':'111','a':'1011','i':'1101','n':'1111','r':'10101','s':'10111','l':'11011','d':'101101','c':'101111','p':'111111','v':'1111011','k':'10111111','q':'110111111','z':'111010101'}
bits = [0]*48+[int(b) for c in 'cq cq prova di ricezione dalla terra ' for b in V[c]+'00']+[1]*32
n = FS*32//1000; ph = [1.]
for b in bits: ph.append(ph[-1] if b else -ph[-1])
k = (1-np.cos(pi*np.arange(n)/n))/2
save('psk31', .4*np.concatenate([a+(b-a)*k for a, b in zip(ph, ph[1:])]).astype(complex), 100_000)
# ---- SSTV Martin M1 (VIS 44): 320x256, green-blue-red, 1500 Hz black, 2300 Hz white
W, H = 320, 256; yy, xx = np.mgrid[0:H, 0:W]
img = np.stack([xx*255//(W-1), yy*255//(H-1), np.where((xx//40+yy//32) % 2, 220, 30)], -1).astype(float)
img[96:160, 110:210] = (255, 40, 40); np.save(f'{out}/sstv.npy', img.astype(np.uint8))
runs = [(1900, .3), (1200, .01), (1900, .3), (1200, .03)]; vis = [44 >> i & 1 for i in range(7)]; vis.append(sum(vis) % 2)
runs += [(1100 if v else 1300, .03) for v in vis]+[(1200, .03)]; px = .4576e-3
for y in range(H):
    runs += [(1200, .004862), (1500, .000572)]
    for c in (1, 2, 0): runs += [(1500+800*v/255, px) for v in img[y, :, c]]+[(1500, .000572)]
runs = [(0, .5)]+runs+[(0, 1.)]
z = tones(runs)
save('sstv_usb', .4*z, 100_000)
save('sstv_fm', .4*np.exp(2j*pi*3000*np.cumsum(z.real.astype(np.float32), dtype=np.float64)/FS), 100_000)
