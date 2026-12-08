"""Reads a My Slots export (format v1) and prints one line per spin as CSV."""
import base64, sys, zlib, uuid, datetime

ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"

def decode(text):
    text = text.strip()
    prefix = "myslots:v1:"
    if not text.lower().startswith(prefix):
        raise ValueError("not a My Slots v1 export")
    body = "".join(text[len(prefix):].split()).rstrip("=").replace("+", "-").replace("/", "_")
    raw = zlib.decompress(base64.urlsafe_b64decode(body + "=" * (-len(body) % 4)), -15)
    payload, crc = raw[:-4], int.from_bytes(raw[-4:], "big")
    if zlib.crc32(payload) != crc or payload[:3] != b"MS\x01":
        raise ValueError("damaged export")
    pos = 3
    def varint():
        nonlocal pos
        value = shift = 0
        while True:
            b = payload[pos]; pos += 1
            value |= (b & 0x7F) << shift
            if not b & 0x80:
                return value
            shift += 7
    n = varint()
    times, t = [], 0
    for k in range(n):
        t = varint() if k == 0 else t + varint()
        times.append(t)
    flags = int.from_bytes(payload[pos:pos + (n + 7) // 8], "big") if n else 0
    flag_bits = ((n + 7) // 8) * 8
    pos += (n + 7) // 8
    bits = int.from_bytes(payload[pos:], "big")
    total = len(payload[pos:]) * 8
    for k in range(n):
        auto = (flags >> (flag_bits - 1 - k)) & 1
        chunk = (bits >> (total - 74 * (k + 1))) & ((1 << 74) - 1)
        rand_a, rand_b = chunk >> 62, chunk & ((1 << 62) - 1)
        value = (times[k] << 80) | (0x7 << 76) | (rand_a << 64) | (0b10 << 62) | rand_b
        v, reels = rand_b % 36**5, ""
        for _ in range(5):
            reels = ALPHABET[v % 36] + reels
            v //= 36
        yield uuid.UUID(int=value), times[k], reels, bool(auto)

if __name__ == "__main__":
    print("id,utc,reels,auto")
    for spin_id, ms, reels, auto in decode(sys.stdin.read()):
        when = datetime.datetime.fromtimestamp(ms / 1000, datetime.timezone.utc).isoformat(timespec="milliseconds")
        print(f"{spin_id},{when},{reels},{str(auto).lower()}")
