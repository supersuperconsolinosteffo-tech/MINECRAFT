#!/usr/bin/env python3
"""Minimal, dependency-free Java class file reader used by the build verification tools."""
import struct


class ClassFile:
    def __init__(self, data):
        if data[:4] != b'\xca\xfe\xba\xbe':
            raise ValueError('not a class file')
        self.major = struct.unpack_from('>H', data, 6)[0]
        self.minor = struct.unpack_from('>H', data, 4)[0]
        pos = 10
        count = struct.unpack_from('>H', data, 8)[0]
        cp = [None] * count
        i = 1
        while i < count:
            tag = data[pos]
            pos += 1
            if tag == 1:
                length = struct.unpack_from('>H', data, pos)[0]
                pos += 2
                cp[i] = ('utf8', data[pos:pos + length].decode('utf-8', 'replace'))
                pos += length
            elif tag in (3, 4):
                pos += 4
            elif tag in (5, 6):
                pos += 8
                i += 1
            elif tag in (7, 8, 16, 19, 20):
                cp[i] = (tag, struct.unpack_from('>H', data, pos)[0])
                pos += 2
            elif tag in (9, 10, 11, 12, 17, 18):
                cp[i] = (tag, struct.unpack_from('>HH', data, pos))
                pos += 4
            elif tag == 15:
                pos += 3
            else:
                raise ValueError('unsupported constant pool tag %d' % tag)
            i += 1
        self.cp = cp
        self.access = struct.unpack_from('>H', data, pos)[0]
        pos += 2
        self.this_class = self.class_name(struct.unpack_from('>H', data, pos)[0])
        pos += 2
        self.super_class = self.class_name(struct.unpack_from('>H', data, pos)[0])
        pos += 2
        iface_count = struct.unpack_from('>H', data, pos)[0]
        pos += 2
        self.interfaces = []
        for _ in range(iface_count):
            self.interfaces.append(self.class_name(struct.unpack_from('>H', data, pos)[0]))
            pos += 2
        self.fields, pos = self._members(data, pos, False)
        self.methods, pos = self._members(data, pos, True)

    def utf8(self, index):
        entry = self.cp[index] if 0 < index < len(self.cp) else None
        if entry and entry[0] == 'utf8':
            return entry[1]
        return None

    def class_name(self, index):
        if index == 0:
            return None
        entry = self.cp[index]
        if entry and entry[0] == 7:
            return self.utf8(entry[1])
        return None

    def _members(self, data, pos, is_method):
        count = struct.unpack_from('>H', data, pos)[0]
        pos += 2
        out = []
        for _ in range(count):
            access, name_idx, desc_idx = struct.unpack_from('>HHH', data, pos)
            pos += 6
            attr_count = struct.unpack_from('>H', data, pos)[0]
            pos += 2
            for _ in range(attr_count):
                _name = struct.unpack_from('>H', data, pos)[0]
                length = struct.unpack_from('>I', data, pos + 2)[0]
                pos += 6 + length
            out.append((access, self.utf8(name_idx), self.utf8(desc_idx)))
        return out, pos

    def referenced_classes(self):
        """Every internal class name mentioned in the constant pool."""
        names = set()
        for entry in self.cp:
            if entry and entry[0] == 7:
                name = self.utf8(entry[1])
                if name:
                    names.add(name)
        return names

    def method_names(self):
        return {name for _access, name, _desc in self.methods}

    def describe(self):
        return '%s (major %d, %d methods, %d fields)' % (
            self.this_class, self.major, len(self.methods), len(self.fields))
