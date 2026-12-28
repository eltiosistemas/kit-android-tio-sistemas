# Crea las muestras de las pruebas (python muestras.py). Son dibujos inventados, no fotos de nadie.
import io, struct, zipfile, sys, os
from PIL import Image, ImageDraw, PngImagePlugin
D = os.path.join(os.path.dirname(os.path.abspath(__file__)), 'app/src/test/resources/')
im = Image.new('RGB', (64, 48), (20, 90, 40)); d = ImageDraw.Draw(im); d.ellipse((10, 8, 40, 38), fill=(240, 200, 30)); d.line((0, 47, 63, 0), fill=(200, 20, 20), width=3)
e = Image.Exif(); e[0x10F] = 'Marca'; e[0x110] = 'Modelo 6'; e[0x131] = 'Prog 1'; e[0x112] = 6; e[0x13B] = 'Ana Ñu'.encode(); e[0x132] = '2026:01:02 03:04:05'
x = e.get_ifd(0x8769); x[0x9003] = '2026:01:02 03:04:05'; x[0x829A] = 0.008; x[0x829D] = 1.8; x[0xA431] = 'SERIE99'; x[0x9286] = b'ASCII\0\0\0hola'
g = e.get_ifd(0x8825); g[1] = 'S'; g[2] = (12.0, 30.0, 36.0); g[3] = 'W'; g[4] = (77.0, 1.0, 48.0); g[6] = 154.5
xmp = b'<x:xmpmeta xmlns:x="adobe:ns:meta/"><rdf:RDF xmlns:rdf="r"><rdf:Description xmp:CreatorTool="Editor X" photoshop:City="Lima"><dc:creator><rdf:Seq><rdf:li>Ana</rdf:li><rdf:li>Luis</rdf:li></rdf:Seq></dc:creator></rdf:Description></rdf:RDF></x:xmpmeta>'
b = io.BytesIO(); im.save(b, 'JPEG', exif=e, xmp=xmp, comment=b'nota secreta', quality=90, progressive=True); j = b.getvalue()
iptc = b'\x1c\x02\x5a\x00\x04Lima\x1c\x02\x50\x00\x03Ana'; ps = b'Photoshop 3.0\0' + b'8BIM\x04\x04\0\0' + struct.pack('>I', len(iptc)) + iptc + b'\0' * (len(iptc) & 1); j = j[:2] + b'\xff\xed' + struct.pack('>H', len(ps) + 2) + ps + j[2:]
open(D + 'foto.jpg', 'wb').write(j + b'\0\0\0\x18ftypmp42VIDEOESCONDIDO')
p = PngImagePlugin.PngInfo(); p.add_text('Author', 'Ana'); p.add_text('parameters', 'un gato', zip=True); p.add_itxt('Comment', 'ñandú', zip=True); im.save(D + 'imagen.png', pnginfo=p, exif=e)
im.save(D + 'imagen.webp', exif=e, xmp=xmp, quality=80); im.save(D + 'imagen.avif', exif=e, xmp=xmp, quality=80)
im.save(D + 'dibujo.gif', comment=b'hecho por Ana', save_all=True, append_images=[im.rotate(90)], loop=0, duration=100)
def c(t, *h): h = b''.join(h); return struct.pack('>I', len(h) + 8) + t + h
def u(*n): return struct.pack('>%dI' % len(n), *n)
F = 3850000000
def trak(h, entrada, off, tams, extra=b''):
    st = c(b'stbl', c(b'stsd', u(0, 1), entrada), c(b'stts', u(0, 1, len(tams), 100)), c(b'stsc', u(0, 1, 1, len(tams), 1)), c(b'stsz', u(0, 0, len(tams), *tams)), c(b'stco', u(0, 1, off)))
    return c(b'trak', c(b'tkhd', u(0, F, F, 1, 0, 300), b'\0' * 16, u(0, 65536, 0, -65536 & 0xffffffff, 0, 0, 0, 0, 0x40000000), u(64 << 16, 48 << 16)), c(b'mdia', c(b'mdhd', u(0, F, F, 1000, 300, 0)), c(b'hdlr', u(0, 0), h, b'\0' * 12, b'NombreGestor\0'), c(b'minf', st)), extra)
def mp4(primero):
    v = b'VIDEOBYTES' * 3; gp = b'GPSRECORRIDOSECRETO!'; ft = c(b'ftyp', b'isom', u(0), b'isommp42'); md = c(b'mdat', v, gp); o = 0
    for _ in range(2):
        ent = c(b'avc1', b'\0' * 7 + b'\1', b'\0' * 16, struct.pack('>HH', 64, 48), b'\0' * 14, b'\x0cCompresorXYZ' + b'\0' * 19, b'\0\x18\xff\xff')
        xy = '-12.0464-077.0428/'.encode(); datos = c(b'udta', c(b'\xa9xyz', struct.pack('>HH', len(xy), 0x15c7), xy), c(b'\xa9mak', struct.pack('>HH', 5, 0), b'Marca'))
        ks = [b'com.android.manufacturer', b'com.apple.quicktime.location.ISO6709']; vs = [b'Fabrica', b'-12.0464-077.0428/']
        me = c(b'meta', u(0), c(b'hdlr', u(0, 0), b'mdta', b'\0' * 13), c(b'keys', u(0, 2), *[c(b'mdta', k) for k in ks]), c(b'ilst', *[c(struct.pack('>I', i + 1), c(b'data', u(1, 0), q)) for i, q in enumerate(vs)]))
        mv = c(b'moov', c(b'mvhd', u(0, F, F, 1000, 300), b'\0' * 80), trak(b'vide', ent, o, [10, 10, 10]), trak(b'meta', c(b'gpmd', b'\0' * 8), o + 30, [8, 12]), datos, me)
        o = len(ft) + (len(mv) if primero else 0) + 8
    return ft + (mv + md if primero else md + mv) + c(b'uuid', bytes.fromhex('be7acfcb97a942e89c71999491e3afac'), xmp) + c(b'sefd', b'SECRETOSAMSUNG')
open(D + 'video.mp4', 'wb').write(mp4(True)); open(D + 'video2.mp4', 'wb').write(mp4(False))
def t3(i, t): return i + u(len(t) + 1) + b'\0\0\0' + t
fr = t3(b'TIT2', b'Cancion') + t3(b'TPE1', b'Ana'); audio = b'\xff\xfb\x90\x00' + b'SONIDO' * 20
open(D + 'audio.mp3', 'wb').write(b'ID3\3\0\0' + bytes([0, 0, len(fr) >> 7, len(fr) & 127]) + fr + audio + b'TAG' + b'Cancion'.ljust(30, b'\0') + b'Ana'.ljust(30, b'\0') + b'\0' * 30 + b'2026' + b'\0' * 31)
with zipfile.ZipFile(D + 'papel.docx', 'w', zipfile.ZIP_DEFLATED) as z:
    z.writestr('[Content_Types].xml', '<Types/>'); z.writestr('docProps/core.xml', '<cp:coreProperties><dc:creator>Ana Pérez</dc:creator><cp:lastModifiedBy>Luis</cp:lastModifiedBy></cp:coreProperties>'); z.writestr('docProps/app.xml', '<Properties><Application>Word</Application><Company>ACME</Company></Properties>'); z.writestr('word/document.xml', '<w:t>Hola</w:t>'); z.writestr('word/media/image1.jpeg', j)
open(D + 'hoja.pdf', 'wb').write(b'%PDF-1.4\n1 0 obj<</Author(Ana \\(jefa\\))/Producer<FEFF0050>/CreationDate(D:20260102)>>endobj\n2 0 obj<</Type /Page >>endobj\n%%EOF')
