#!/usr/bin/env python3
"""Tiny class-file dumper used to verify API signatures while writing the plugin.

Usage: python3 tools/jardump.py <jar> <class.name.with.dots> [--fields]
Only parses what is needed: constant pool, access flags, class name, methods/fields.
"""
import struct
import sys
import zipfile

class Reader:
    def __init__(self, data):
        self.data = data
        self.pos = 0
    def u1(self):
        v = self.data[self.pos]; self.pos += 1; return v
    def u2(self):
        v = struct.unpack_from('>H', self.data, self.pos)[0]; self.pos += 2; return v
    def u4(self):
        v = struct.unpack_from('>I', self.data, self.pos)[0]; self.pos += 4; return v
    def bytes(self, n):
        v = self.data[self.pos:self.pos+n]; self.pos += n; return v

def parse_cp(r):
    count = r.u2()
    cp = [None]*count
    i = 1
    while i < count:
        tag = r.u1()
        if tag == 1:
            ln = r.u2(); cp[i] = ('utf8', r.bytes(ln).decode('utf-8', 'replace'))
        elif tag in (3, 4):
            r.u4(); cp[i] = ('num', None)
        elif tag in (5, 6):
            r.u4(); r.u4(); cp[i] = ('long', None); i += 1
        elif tag in (7, 8, 16, 19, 20):
            cp[i] = ('ref', r.u2())
        elif tag in (9, 10, 11, 12, 17, 18):
            a = r.u2(); b = r.u2(); cp[i] = ('ref2', (a, b))
        elif tag == 15:
            r.u1(); r.u2(); cp[i] = ('mh', None)
        else:
            raise ValueError('unknown cp tag %d at %d' % (tag, i))
        i += 1
    return cp

def utf8(cp, idx):
    e = cp[idx]
    return e[1] if e and e[0] == 'utf8' else '?'

def cls_name(cp, idx):
    if idx == 0: return '?'
    e = cp[idx]
    if e and e[0] == 'ref':
        return utf8(cp, e[1])
    return '?'

def dump(jar, target, show_fields=False):
    with zipfile.ZipFile(jar) as z:
        name = target.replace('.', '/') + '.class'
        if name not in z.namelist():
            print('missing', name); return
        data = z.read(name)
    r = Reader(data)
    r.u4(); r.u2(); r.u2()
    cp = parse_cp(r)
    access = r.u2()
    this_class = r.u2(); super_class = r.u2()
    ifaces = [cls_name(cp, r.u2()) for _ in range(r.u2())]
    print('class %s (flags=0x%x) extends %s implements %s' % (cls_name(cp, this_class), access, cls_name(cp, super_class), ifaces))
    if show_fields:
        for _ in range(r.u2()):
            fa = r.u2(); fn = utf8(cp, r.u2()); fd = utf8(cp, r.u2())
            for _ in range(r.u2()):
                r.u2(); r.u4()
            print('  field 0x%x %s %s' % (fa, fn, fd))
    methods = []
    for _ in range(r.u2()):
        ma = r.u2(); mn = utf8(cp, r.u2()); md = utf8(cp, r.u2())
        for _ in range(r.u2()):
            r.u2(); r.u4()
        methods.append((ma, mn, md))
    for ma, mn, md in sorted(methods, key=lambda m: m[1]):
        if mn in ('<clinit>',): continue
        print('  method 0x%04x %s%s' % (ma, mn, md))

if __name__ == '__main__':
    jar = sys.argv[1]; target = sys.argv[2]
    dump(jar, target, '--fields' in sys.argv)
