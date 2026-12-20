"""rtl_tcp server with known signals on their real frequencies (1 MS/s)."""
import socket, struct, sys, threading, time, numpy as np
from scipy.signal import resample_poly
S=sys.argv[1].rstrip('/')+'/'          # folder written by make_signals.py and make_signals2.py
# file, its rate, centre that puts the signal on the air where it belongs
SIG=[('aprs',2400000,144_600_000),('ais',2400000,162_000_000),('fm_rds',2400000,99_400_000),('sstv_usb',1000000,14_130_000),('rtty_mark_high',1000000,14_085_000-100_000),('psk31',1000000,14_070_500-100_000)]
rng=np.random.default_rng(9); noise=(rng.normal(size=1<<20)+1j*rng.normal(size=1<<20)).astype(np.complex64)*.02
data=[]
for f,r,c in SIG:
    d=np.fromfile(S+f+'.cu8',np.uint8)
    if r!=1000000:
        x=d.astype(np.float32)-127.5; z=resample_poly(x[::2]+1j*x[1::2],5,12); d=np.empty(2*len(z),np.uint8); d[::2]=np.clip(z.real+127.5,0,255); d[1::2]=np.clip(z.imag+127.5,0,255)
    data.append((f,c,d))
print('ready',flush=True)
srv=socket.socket(); srv.setsockopt(socket.SOL_SOCKET,socket.SO_REUSEADDR,1); srv.bind(('127.0.0.1',12345)); srv.listen(1)
while True:
    c,_=srv.accept(); st={'f':100_000_000,'r':1_000_000}; print('connected',flush=True); c.sendall(b'RTL0'+struct.pack('>II',5,29))
    def commands():
        buf=b''
        try:
            while (b:=c.recv(64)):
                buf+=b
                while len(buf)>=5:
                    k,v=struct.unpack('>BI',buf[:5]); buf=buf[5:]
                    if k==1: st['f']=v; print('tune',v,flush=True)
                    if k==2: st['r']=v; print('rate',v,flush=True)
        except OSError: pass
    threading.Thread(target=commands,daemon=True).start()
    n=0; N=50_000; t0=time.time(); sel=None
    try:
        while True:
            f=st['f']; m=min(data,key=lambda x:abs(x[1]+100_000-f))
            if m is not sel or f!=lastf: sel,lastf,s0=m,f,n
            if abs(m[1]-f)<500_000:
                i=((n-s0)%(len(m[2])//2-N))*2; d=m[2][i:i+2*N].astype(np.float32)-127.5; z=(d[::2]+1j*d[1::2])/127.5
                z=z*np.exp(2j*np.pi*(((m[1]-f)*(n+np.arange(N,dtype=np.float64))/1e6)%1))
            else: k=n%(len(noise)-N); z=noise[k:k+N]
            o=np.empty(2*N,np.uint8); o[::2]=np.clip(z.real*127.5+127.5,0,255); o[1::2]=np.clip(z.imag*127.5+127.5,0,255); c.sendall(o.tobytes()); n+=N
            time.sleep(max(0,t0+n/1e6-time.time()))
    except OSError as e: print('closed',e,flush=True)
