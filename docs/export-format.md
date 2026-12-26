# Export format, version 1

An export holds every spin on a phone as one line of text. Copying, sharing, saving and importing
all use this format, and [sharing with everyone](sharing.md) sends the
[binary payload](#binary-payload) as it is. This document describes it completely, so other tools can read and write it.
[`tools/decode_myslots.py`](tools/decode_myslots.py) is a 50-line reference reader in Python with
no dependencies.

## Overview

```
myslots:v1:<payload>
```

- `myslots:v1:` names the format and its version. Readers compare the prefix without regard to
  case. A newer app that writes `v2` will still read `v1`; an older app shown `v2` says to update.
- `<payload>` is Base64 with the URL-safe alphabet (`A–Z a–z 0–9 - _`) and no padding, of a **raw
  DEFLATE** stream (RFC 1951, no zlib or gzip header) of the binary payload below.
- Readers ignore whitespace and line breaks anywhere in the payload, accept `=` padding, and accept
  the standard Base64 alphabet (`+` and `/`), because chat apps wrap long lines and some tools
  re-encode.

## Why it is so small

A spin's [UUIDv7](https://www.rfc-editor.org/rfc/rfc9562#name-uuid-version-7) already contains
its time (the first 48 bits) and its result (the five symbols are computed from the last 62 bits;
see [The symbols](#the-symbols)). So the format stores only the IDs and one bit per spin for
"auto spin pressed the button". Times are stored as gaps between consecutive spins, which are
small, and the random bits are packed with no padding. The 74 random bits per spin can't be
compressed, so a spin costs about 10.6 bytes, or about 14 Base64 characters. 1,000,000 spins come
to about 14 MB of text.

## Binary payload

All integers are big-endian unless they are varints. Spins are in ascending ID order, which for
UUIDv7 is time order; IDs are unique.

| Field | Size | Contents |
|---|---|---|
| magic | 2 bytes | `M` `S` (0x4D 0x53) |
| version | 1 byte | 0x01 |
| count | varint | number of spins, *n* |
| times | *n* varints | the first spin's `unix_ts_ms`, then for each later spin the difference from the previous one (never negative) |
| auto flags | ⌈*n*/8⌉ bytes | one bit per spin, in spin order, most significant bit first; 1 means auto spin pressed the button; the last byte is padded with zero bits |
| random bits | ⌈74*n*/8⌉ bytes | for each spin, `rand_a` (12 bits) then `rand_b` (62 bits), packed most significant bit first with no gaps; the last byte is padded with zero bits |
| checksum | 4 bytes | CRC-32 (the zlib/PNG polynomial) of every byte above |

A **varint** is an unsigned LEB128 number: 7 bits per byte, least significant group first, with
the top bit set on every byte except the last.

The payload must end exactly after the checksum. A reader rejects an export whose magic, version,
checksum or length is wrong, or whose timestamps reach 2⁴⁸.

## Rebuilding the IDs

Each spin's 128-bit UUIDv7 is

```
unix_ts_ms (48 bits) | 0111 (version) | rand_a (12 bits) | 10 (variant) | rand_b (62 bits)
```

## The symbols

The five symbols come from `rand_b` alone:

1. `v = rand_b mod 60,466,176` (that is, 36⁵).
2. Write `v` as five base-36 digits, most significant first. The first digit is reel 1 (leftmost).
3. Digits 0–25 are `A`–`Z` and 26–35 are `0`–`9`.

For example, `rand_b = 2 × 36⁴ + 35 = 3,359,267` gives the digits 2, 0, 0, 0, 35, which read
`CAAA9`.

The outcome (win, jackpot or nothing) follows from the symbols by the rules in the
[README](../README.md#the-rules). The app recomputes everything on import and never trusts
anything but the IDs.

## Test vector

These three spins:

| ID | Time (UTC) | Reels | Auto |
|---|---|---|---|
| `019afe1e-80a6-702f-b6c9-2e86a126df22` | 2025-12-08T13:20:03.238Z | `2YIES` | no |
| `019afe1e-8bbe-7763-8935-4e470b23771d` | 2025-12-08T13:20:06.078Z | `90WP7` | yes |
| `019afe1e-9831-75d4-bb49-6c2c5af2eda5` | 2025-12-08T13:20:09.265Z | `NED5Z` | no |

export as

```
myslots:v1:AS8A0P9NUwEDpoH68K8zmBbzGEAC_bJLoahJt8idjJNU5HCyN3HV1O0lsLFry7aUZBZuuQ
```

Decoding it with the reference script:

```bash
echo 'myslots:v1:AS8A0P9NUwEDpoH68K8zmBbzGEAC_bJLoahJt8idjJNU5HCyN3HV1O0lsLFry7aUZBZuuQ' | python3 docs/tools/decode_myslots.py
```

```
id,utc,reels,auto
019afe1e-80a6-702f-b6c9-2e86a126df22,2025-12-08T13:20:03.238+00:00,2YIES,false
019afe1e-8bbe-7763-8935-4e470b23771d,2025-12-08T13:20:06.078+00:00,90WP7,true
019afe1e-9831-75d4-bb49-6c2c5af2eda5,2025-12-08T13:20:09.265+00:00,NED5Z,false
```

(DEFLATE output can differ between compressors, so a different writer may produce a different
string for the same spins. Any reader must accept any valid DEFLATE stream.)

## Importing

Imports merge: a spin whose ID is already stored is skipped, and nothing is ever deleted. Importing
the same export twice adds nothing the second time.

## Size limits in the app

| Where | Limit | Why |
|---|---|---|
| Copy to clipboard | 250,000 characters (about 17,000 spins) | Android moves clipboard text through a Binder buffer of about 1 MB, at two bytes per character |
| Share as text | 100,000 characters | Larger exports are shared as a `.txt` file instead |
| Open or receive a file | 256 MB | Protects memory |
| Decompressed payload | 512 MB | Protects against a hostile paste |

## Writing a future version

A `v2` must use a new prefix and a new version byte. Readers that know `v1` refuse `v2` with a
message to update. Readers that know `v2` must keep reading `v1`.
