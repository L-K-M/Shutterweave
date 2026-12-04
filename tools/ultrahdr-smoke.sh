#!/bin/sh
# Host-only codec smoke test; requires a checkout at the pinned revision and libjpeg-turbo.
set -eu
if [ "$#" -ne 2 ]; then echo "usage: $0 /path/to/libultrahdr /path/to/output-dir" >&2; exit 2; fi
src=$1
out=$2
revision=e5f5a022fe96fc4dc2ee35c19f733a50df807abe
[ "$(git -C "$src" rev-parse HEAD)" = "$revision" ] || { echo "Wrong libultrahdr revision" >&2; exit 1; }
git -C "$src" diff --quiet HEAD -- || { echo "libultrahdr tracked sources are modified" >&2; exit 1; }
mkdir -p "$out"
cmake -S "$src" -B "$out/build" -DCMAKE_BUILD_TYPE=Release -DUHDR_ENABLE_HEIF=OFF -DUHDR_WRITE_XMP=ON -DUHDR_WRITE_ISO=ON
cmake --build "$out/build" -j 4
python3 - "$out" <<'PY'
import pathlib, struct, sys
out = pathlib.Path(sys.argv[1])
with (out / 'hdr.rgba').open('wb') as f:
    for y in range(64):
        for x in range(64):
            v = 2.0 if 20 <= x < 44 and 20 <= y < 44 else (1.0 if 8 <= x < 16 and 8 <= y < 16 else 0.5)
            f.write(struct.pack('<eeee', v, v, v, 1.0))
(out / 'base.ppm').write_bytes(b'P6\n64 64\n255\n' + bytes([188, 188, 188]) * 4096)
PY
cjpeg -quality 95 -outfile "$out/base.jpg" "$out/base.ppm"
"$out/build/ultrahdr_app" -m 0 -p "$out/hdr.rgba" -a 4 -t 0 -i "$out/base.jpg" -w 64 -h 64 -M 0 -C 0 -c 0 -k 1 -K 4 -L 812 -z "$out/ultrahdr.jpg"
"$out/build/ultrahdr_app" -m 1 -j "$out/ultrahdr.jpg" -P > "$out/probe.txt"
grep -q 'hdrCapacityMax 4' "$out/probe.txt"
djpeg -ppm -outfile "$out/base-decoded.ppm" "$out/base.jpg"
djpeg -ppm -outfile "$out/ultrahdr-decoded.ppm" "$out/ultrahdr.jpg"
cmp "$out/base-decoded.ppm" "$out/ultrahdr-decoded.ppm"
echo 'PASS: host codec smoke, 4x capacity, identical ordinary JPEG decoded base. Independent gain-map and device validation still required.'
python3 - "$out" <<'PY'
import pathlib, re, sys
out = pathlib.Path(sys.argv[1]); data = (out / 'ultrahdr.jpg').read_bytes()
starts = [i for i in range(len(data) - 1) if data[i:i+2] == b'\xff\xd8']
assert len(starts) == 2 and starts[0] == 0, starts
for key in (b'GainMapMin', b'GainMapMax', b'Gamma', b'OffsetSDR', b'OffsetHDR', b'HDRCapacityMin', b'HDRCapacityMax'):
    assert re.search(rb'hdrgm:' + key + rb'="[-+0-9.eE]+"', data), key
assert b'urn:iso:std:iso:ts:21496:-1' in data
(out / 'gain.jpg').write_bytes(data[starts[1]:])
PY
djpeg -grayscale -pnm -outfile "$out/gain.pgm" "$out/gain.jpg"
python3 - "$out" <<'PY'
import math, pathlib, re, sys
out=pathlib.Path(sys.argv[1]); jpeg=(out/'ultrahdr.jpg').read_bytes()
def meta(name): return float(re.search(rb'hdrgm:' + name.encode() + rb'="([-+0-9.eE]+)"', jpeg).group(1))
def pixels(name, magic):
    data=(out/name).read_bytes(); prefix=magic+b'\n64 64\n255\n'; assert data.startswith(prefix); return data[len(prefix):]
gain=pixels('gain.pgm',b'P5'); base=pixels('base-decoded.ppm',b'P6')
lo,hi,gamma,os,oh,cmin,cmax=[meta(x) for x in ('GainMapMin','GainMapMax','Gamma','OffsetSDR','OffsetHDR','HDRCapacityMin','HDRCapacityMax')]
assert abs(cmin)<1e-4 and abs(cmax-2)<1e-4 and gamma==1.0
for x,y in ((5,5),(32,32)):
    p=y*64+x; s=base[p*3]/255; linear=s/12.92 if s<=.04045 else ((s+.055)/1.055)**2.4
    gainlog=lo+(hi-lo)*(gain[p]/255)**(1/gamma)
    values=[(linear+os)*2**(gainlog*max(0,min(1,(math.log2(boost)-cmin)/(cmax-cmin))))-oh for boost in (1,2,4)]
    expected=(.5,.5,.5) if x==5 else (.5,1,2)
    assert all(abs(v-e)<=.05*e for v,e in zip(values,expected)), (values,expected)
    print('patch',x,y,'reconstruction:',*(round(v,4) for v in values))
print('PASS: independently parsed XMP and gain JPEG, reconstructed 1x/2x/4x patches')
PY
"$out/build/ultrahdr_app" -m 0 -p "$out/hdr.rgba" -a 4 -t 0 -i "$out/base.jpg" -w 64 -h 64 -M 0 -C 0 -c 0 -k 1 -K 4 -L 812 -G 2 -z "$out/gamma2.jpg"
python3 - "$out" <<'PY'
import pathlib,re,sys
out=pathlib.Path(sys.argv[1]); data=(out/'gamma2.jpg').read_bytes()
assert float(re.search(rb'hdrgm:Gamma="([-+0-9.eE]+)"',data).group(1))==2
starts=[i for i in range(len(data)-1) if data[i:i+2]==b'\xff\xd8']; assert len(starts)==2
(out/'gamma2-gain.jpg').write_bytes(data[starts[1]:])
PY
djpeg -grayscale -pnm -outfile "$out/gamma2-gain.pgm" "$out/gamma2-gain.jpg"
python3 - "$out" <<'PY'
import pathlib,re,sys
out=pathlib.Path(sys.argv[1]); data=(out/'gamma2.jpg').read_bytes()
def val(name): return float(re.search(rb'hdrgm:'+name.encode()+rb'="([-+0-9.eE]+)"',data).group(1))
b=(out/'gamma2-gain.pgm').read_bytes(); prefix=b'P5\n64 64\n255\n'; assert b.startswith(prefix); gain=b[len(prefix):][12*64+12]/255
log_gain=val('GainMapMin')+(val('GainMapMax')-val('GainMapMin'))*gain**(1/val('Gamma'))
linear=.5029; output=(linear+val('OffsetSDR'))*2**log_gain-val('OffsetHDR')
assert abs(output-1)<.05, (gain,output)
print('PASS: non-default gamma reconstruction at intermediate gain:',round(output,4))
PY
