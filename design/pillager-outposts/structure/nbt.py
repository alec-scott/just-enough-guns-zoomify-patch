"""Minimal big-endian NBT reader and writer for structure templates (gzip-compressed, root compound)."""
import gzip
import io
import struct

END, BYTE, SHORT, INT, LONG, FLOAT, DOUBLE, BYTE_ARRAY, STRING, LIST, COMPOUND, INT_ARRAY, LONG_ARRAY = range(13)


class Tag:
    """A value with an explicit NBT type, for numbers that must not be written as Int."""

    def __init__(self, kind, value):
        self.kind = kind
        self.value = value

    def __eq__(self, other):
        return isinstance(other, Tag) and (self.kind, self.value) == (other.kind, other.value)

    def __repr__(self):
        return f'Tag({self.kind}, {self.value!r})'


def byte(v):
    return Tag(BYTE, v)


def kind_of(value):
    if isinstance(value, Tag):
        return value.kind
    if isinstance(value, bool):
        return BYTE
    if isinstance(value, int):
        return INT
    if isinstance(value, float):
        return DOUBLE
    if isinstance(value, str):
        return STRING
    if isinstance(value, dict):
        return COMPOUND
    if isinstance(value, list):
        return LIST
    raise TypeError(type(value))


def _string(out, s):
    data = s.encode('utf-8')
    out.write(struct.pack('>H', len(data)))
    out.write(data)


def _payload(out, kind, value):
    if isinstance(value, Tag):
        value = value.value
    if kind == BYTE:
        out.write(struct.pack('>b', int(value)))
    elif kind == SHORT:
        out.write(struct.pack('>h', value))
    elif kind == INT:
        out.write(struct.pack('>i', value))
    elif kind == LONG:
        out.write(struct.pack('>q', value))
    elif kind == FLOAT:
        out.write(struct.pack('>f', value))
    elif kind == DOUBLE:
        out.write(struct.pack('>d', value))
    elif kind == STRING:
        _string(out, value)
    elif kind == LIST:
        inner = kind_of(value[0]) if value else END
        out.write(struct.pack('>bi', inner, len(value)))
        for item in value:
            if kind_of(item) != inner:
                raise TypeError('mixed list')
            _payload(out, inner, item)
    elif kind == COMPOUND:
        for key, item in value.items():
            k = kind_of(item)
            out.write(struct.pack('>b', k))
            _string(out, key)
            _payload(out, k, item)
        out.write(b'\x00')
    elif kind == INT_ARRAY:
        out.write(struct.pack('>i', len(value)))
        out.write(struct.pack(f'>{len(value)}i', *value))
    else:
        raise TypeError(kind)


def write(path, root):
    out = io.BytesIO()
    out.write(struct.pack('>b', COMPOUND))
    _string(out, '')
    _payload(out, COMPOUND, root)
    # A fixed mtime keeps the output byte-for-byte repeatable.
    with open(path, 'wb') as f:
        f.write(gzip.compress(out.getvalue(), mtime=0))


def _read_string(data, at):
    (n,) = struct.unpack_from('>H', data, at)
    return data[at + 2:at + 2 + n].decode('utf-8'), at + 2 + n


def _read(data, at, kind):
    if kind == BYTE:
        return struct.unpack_from('>b', data, at)[0], at + 1
    if kind == SHORT:
        return struct.unpack_from('>h', data, at)[0], at + 2
    if kind == INT:
        return struct.unpack_from('>i', data, at)[0], at + 4
    if kind == LONG:
        return struct.unpack_from('>q', data, at)[0], at + 8
    if kind == FLOAT:
        return struct.unpack_from('>f', data, at)[0], at + 4
    if kind == DOUBLE:
        return struct.unpack_from('>d', data, at)[0], at + 8
    if kind == STRING:
        return _read_string(data, at)
    if kind == BYTE_ARRAY:
        (n,) = struct.unpack_from('>i', data, at)
        return list(data[at + 4:at + 4 + n]), at + 4 + n
    if kind == LIST:
        inner, n = struct.unpack_from('>bi', data, at)
        at += 5
        items = []
        for _ in range(n):
            item, at = _read(data, at, inner)
            items.append(item)
        return items, at
    if kind == COMPOUND:
        result = {}
        while True:
            k = data[at]
            at += 1
            if k == END:
                return result, at
            key, at = _read_string(data, at)
            result[key], at = _read(data, at, k)
    if kind == INT_ARRAY:
        (n,) = struct.unpack_from('>i', data, at)
        return list(struct.unpack_from(f'>{n}i', data, at + 4)), at + 4 + 4 * n
    if kind == LONG_ARRAY:
        (n,) = struct.unpack_from('>i', data, at)
        return list(struct.unpack_from(f'>{n}q', data, at + 4)), at + 4 + 8 * n
    raise ValueError(kind)


def read_bytes(raw):
    data = gzip.decompress(raw)
    if data[0] != COMPOUND:
        raise ValueError('root is not a compound')
    _, at = _read_string(data, 1)
    root, _ = _read(data, at, COMPOUND)
    return root


def read(path):
    with open(path, 'rb') as f:
        return read_bytes(f.read())
