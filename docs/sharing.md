# Sharing with everyone

What My Slots sends and reads when a player turns sharing on. What it means for players is in the
[README](../README.md#sharing-with-everyone).

## The server

Any server that speaks the bridge protocol of
[my blazor playground](https://github.com/kusl/myblazorplayground) will do. It relays opaque records
for any app; its contract is
[`client.md`](https://github.com/kusl/myblazorplayground/blob/main/src/MyBlazorPlayground.Web/wwwroot/bridge/client.md),
also served at `/bridge/client.md`. My Slots uses one channel, which the server's administrator opens
once at `/admin/bridge`:

| Field | Value |
|---|---|
| App | `myslots` |
| Channel | `spins` |
| Largest record (KiB) | 128 |
| Capacity (MiB) | 64 |
| What it carries | Spins shared by My Slots players |

The capacity can be changed later. 64 MiB holds about 5 million spins; beyond it the oldest records are
dropped. A new phone reads the whole channel once, so the capacity is also its largest first download,
plus a third for base64.

Until the channel is open the app says "The server isn't taking My Slots spins at the moment." and tries
again later. Nothing is lost.

## A record

A record is the [binary payload](export-format.md#binary-payload) of export format 1: up to 5,000 spins
of one phone, each as its ID and one bit for auto spin, with a CRC-32 at the end. There is no Base64 or
DEFLATE inside the record, so the same spins always give the same bytes and the same record ID (the
SHA-256 of the record).

The three spins of the [export test vector](export-format.md#test-vector) are this record, 47 bytes:

```
4d530103a681faf0af339816f3184002fdb24ba1a849b7c89d8c9354e470b23771d5d4ed25b0b16bcbb69464166eb9
```

Its ID is `088a16551f9a276cef7419f0a6f2822a761dbbdf32e870106bd9ba469cef0166`.

A reader skips a record that

- doesn't match its ID, is damaged or empty, or has another version byte,
- isn't exactly what a writer would produce for the same spins (sorted by ID, no duplicates).

It ignores single spins dated more than a day in the future. The symbols and the outcome are always
computed from the ID. A future record format gets a new version byte; older apps then skip it and read
it after an update, at the latest with the monthly re-read.

There is no signature. Anyone could make a key, so a signature wouldn't show that a spin was really
drawn, and a key would tie all of a player's spins together for good.

## A sync

1. `GET /bridge/v1`. If the channel's cursor is the stored one, there is nothing to read.
2. Read pages after the stored cursor, 50 records at first, more when they are small. Each page adds to
   everyone's totals and marks this phone's own spins found in it as sent. All of that and the new
   cursor are saved together.
3. Send the spins not marked as sent, oldest first, at most 5,000 to a record and 10 records to a
   request, less if the server's limits are lower.
4. Read again, which counts what was just sent.

A new `epoch` or `reset` clears the totals and every mark: the channel is read from the start, and then
only the spins it lacks are sent. The address of the server plays no part in this. Once in 30 days the
totals are rebuilt from the start of the channel, which also drops what an administrator removed.

## Reading the shared spins

The channel is public. This turns a page of it into export lines, which My Slots can import and
[`tools/decode_myslots.py`](tools/decode_myslots.py) can print as CSV:

```bash
SERVER=https://example.trycloudflare.com
curl -s "$SERVER/bridge/v1/myslots/spins/records?limit=10" | python3 -c '
import base64, json, sys, zlib
for record in json.load(sys.stdin)["records"]:
    deflate = zlib.compressobj(9, zlib.DEFLATED, -15)
    data = deflate.compress(base64.b64decode(record["data"])) + deflate.flush()
    print("myslots:v1:" + base64.urlsafe_b64encode(data).decode().rstrip("="))'
```

Importing them adds other people's spins to your own History. The app itself never does that.
