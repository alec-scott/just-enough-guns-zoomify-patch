import sys, wave, numpy as np
w = wave.open(sys.argv[1]); sr = w.getframerate(); ch = w.getnchannels(); sw = w.getsampwidth()
raw = w.readframes(w.getnframes())
a = np.frombuffer(raw, dtype=np.int16 if sw == 2 else np.float32).reshape(-1, ch).astype(np.float64)
if sw == 2: a /= 32768
L, R = a[:,0], a[:,1]
print('sr', sr, 'ch', ch, 'sw', sw, 'secs', len(L)/sr)
def band(x, lo, hi):
    X = np.fft.rfft(x); f = np.fft.rfftfreq(len(x), 1/sr); X[(f<lo)|(f>hi)] = 0; return np.fft.irfft(X, len(x))
for s in range(int(len(L)/sr)):
    l = L[s*sr:(s+1)*sr]; r = R[s*sr:(s+1)*sr]
    db = lambda x: 10*np.log10(np.mean(x**2)+1e-12)
    ident = np.max(np.abs(l-r)) < 1e-4
    # ITD from low band cross-correlation within +-1 ms
    lb, rb = band(l, 200, 1500), band(r, 200, 1500)
    m = int(sr*0.001)
    cc = [np.dot(lb[m:-m], np.roll(rb, k)[m:-m]) for k in range(-m, m+1)]
    k = int(np.argmax(cc)) - m
    corr = np.max(cc)/np.sqrt(np.dot(lb[m:-m],lb[m:-m])*np.dot(rb[m:-m],rb[m:-m])+1e-12)
    hiL = db(band(l, 5000, 12000)) - db(band(l, 300, 2000)); hiR = db(band(r, 5000, 12000)) - db(band(r, 300, 2000))
    print(f"{s:3d} L{db(l):6.1f} R{db(r):6.1f} ident={int(ident)} itd={k*1e6/sr:6.0f}us corr={corr:.3f} hi-mid L{hiL:6.1f} R{hiR:6.1f}")
