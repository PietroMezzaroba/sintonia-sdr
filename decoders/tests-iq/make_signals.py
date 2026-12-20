#!/usr/bin/env python3
"""Writes 2.4 MS/s unsigned 8 bit IQ files with known content, made without any code of the decoders.
make_signals.py <output dir>"""
import sys, os
import numpy as np
from math import pi
FS = 2_400_000; out = sys.argv[1]; os.makedirs(out, exist_ok=True); rng = np.random.default_rng(1)
def save(name, sig, offset, noise=.02):
    n = len(sig); t = np.arange(n)/FS
    x = sig*np.exp(2j*pi*offset*t) + noise*(rng.normal(size=n)+1j*rng.normal(size=n))
    iq = np.empty(2*n, np.uint8); iq[0::2] = np.clip(x.real*127.5+127.5, 0, 255); iq[1::2] = np.clip(x.imag*127.5+127.5, 0, 255)
    iq.tofile(f'{out}/{name}.cu8'); print(name, n/FS, 's')
def fm(mod, dev): return np.exp(2j*pi*dev*np.cumsum(mod)/FS)
def crc16(data):
    c = 0xFFFF
    for b in data:
        c ^= b
        for _ in range(8): c = c >> 1 ^ 0x8408 if c & 1 else c >> 1
    return (c ^ 0xFFFF).to_bytes(2, 'little')
def stuffed(data):
    bits, ones = [], 0
    for b in data:
        for i in range(8):
            v = b >> i & 1; bits.append(v); ones = ones+1 if v else 0
            if ones == 5: bits.append(0); ones = 0
    return bits
FLAG = [0,1,1,1,1,1,1,0]
def nrzi(bits):
    l, r = 1, []
    for b in bits:
        if not b: l ^= 1
        r.append(l)
    return np.array(r)
# ---- APRS: AX.25, 1200 baud AFSK, FM
def call(c, ssid, last): return bytes(ord(x) << 1 for x in c.ljust(6)) + bytes([0x60 | ssid << 1 | last])
def aprs(info):
    d = call('APRS', 0, 0)+call('IU3TST', 9, 0)+call('WIDE1', 1, 1)+b'\x03\xf0'+info.encode(); d += crc16(d)
    lv = nrzi(FLAG*40+stuffed(d)+FLAG*5); n = int(len(lv)*FS/1200)
    f = np.where(lv[np.minimum((np.arange(n)*1200/FS).astype(int), len(lv)-1)], 1200., 2200.)
    return fm(np.sin(2*pi*np.cumsum(f)/FS), 3000)
gap = np.zeros(FS//2, complex)
save('aprs', .5*np.concatenate([gap, aprs('!4526.40N/01220.30E>Prova Sintonia'), gap, aprs('>stato di prova'), gap]), 144_800_000-144_600_000)
# ---- AIS: GMSK 9600 on both channels
def ais(bits):
    bits = ''.join(bits); d = bytes(int(bits[i:i+8], 2) for i in range(0, len(bits), 8)); d += crc16(d)
    lv = nrzi([0,1]*12+FLAG+stuffed(d)+FLAG+[0]*4)*2.-1; sps = FS//9600; x = np.repeat(lv, sps)
    s = np.sqrt(np.log(2))/(2*pi*.4)*sps; k = np.arange(-2*sps, 2*sps+1); g = np.exp(-k*k/(2*s*s)); return fm(np.convolve(x, g/g.sum(), 'same'), 2400)
b = lambda v, n: format(v & (1 << n)-1, f'0{n}b')
T = '@ABCDEFGHIJKLMNOPQRSTUVWXYZ[\\]^_ !"#$%&\'()*+,-./0123456789:;<=>?'
pos = [b(1,6),b(0,2),b(247123456,30),b(0,4),b(0,8),b(87,10),b(1,1),b(round(9.5*600000),28),b(round(43.5*600000),27),b(900,12),b(90,9),b(30,6),b(0,2),b(0,3),b(0,1),b(0,19)]
name = [b(24,6),b(0,2),b(247123456,30),b(0,2),''.join(b(T.index(c),6) for c in 'NAVE DI PROVA'.ljust(20,'@')),b(0,8)]
sh = lambda x, f: x*np.exp(2j*pi*f*np.arange(len(x))/FS)
save('ais', .5*np.concatenate([gap, sh(ais(pos), -25000), gap, sh(ais(name), 25000), gap, gap]), 0)
# ---- CW
M = {'C':'-.-.','Q':'--.-','I':'..','U':'..-','3':'...--','T':'-','S':'...','E':'.','K':'-.-',' ':' '}
dot = int(FS*.06); key = [np.zeros(FS//2)]
for c in 'CQ CQ IU3TST IU3TST TEST K':
    if c == ' ': key.append(np.zeros(4*dot)); continue
    for e in M[c]: key += [np.ones(dot if e == '.' else 3*dot), np.zeros(dot)]
    key.append(np.zeros(2*dot))
key = np.concatenate(key+[np.zeros(FS)]); r = np.hanning(2*int(.004*FS)); key = np.convolve(key, r/r.sum(), 'same') if len(key) < 1 else key
save('cw', .4*key.astype(complex), 100_000)
# ---- FM broadcast with stereo pilot and RDS
def block(v, off):
    r = v << 10
    for i in range(25, 9, -1):
        if r >> i & 1: r ^= 0x5B9 << i-10
    return format(v << 10 | (r & 0x3FF) ^ off, '026b')
def group(a, b_, c, d): return block(a,0x0FC)+block(b_,0x198)+block(c,0x168)+block(d,0x1B4)
PI, PTY = 0x5201, 10; PS = 'SINTONIA'; RT = 'Prova RDS di Sintonia dal Pixel\r'.ljust(32); w = lambda s: ord(s[0]) << 8 | ord(s[1])
bits = ''; secs = 12
while len(bits) < secs*1187.5:
    for i in range(4): bits += group(PI, PTY << 5 | 8 | i, 0xE0CD, w(PS[2*i:2*i+2]))
    for i in range(8): bits += group(PI, 2 << 12 | PTY << 5 | i, w(RT[4*i:4*i+2]), w(RT[4*i+2:4*i+4]))
n = secs*FS; t = np.arange(n)/FS; diff = np.cumsum([int(x) for x in bits]) % 2
half = (t*2375).astype(int); sym = np.where(diff[half//2] ^ (half & 1), 1., -1.)
k = int(FS/2375); kern = np.hanning(k); sym = np.convolve(sym, kern/kern.sum(), 'same')
left, right = np.sin(2*pi*440*t), np.sin(2*pi*1000*t); p = 2*pi*19000*t
for name, rds in ('fm_rds', np.sin(3*p)), ('fm_rds_quadrature', np.cos(3*p)):
    save(name, .5*fm(.4*(left+right)/2+.4*(left-right)/2*np.sin(2*p)+.1*np.sin(p)+.06*sym*rds, 75000), 300_000)
    save(name+'_noisy', .08*fm(.4*(left+right)/2+.4*(left-right)/2*np.sin(2*p)+.1*np.sin(p)+.03*sym*rds, 75000), 301_500, .06)
