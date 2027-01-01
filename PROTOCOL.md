# Remote Mouse server protocol (from the Android client v5.323)

## Discovery
- Client broadcasts UDP `Hello` to port 1978 every 300 ms (original: one computed broadcast address only).
- Servers reply to UDP port 2008: `BC` + 3-char length + name. Name may end in `:SETAPP`.

## TCP session (port 1978)
- Connect with a 3 s timeout, TCP_NODELAY.
- Server sends `SIN` + 3-char length + payload: `type needPwd serverPwd ver [mac=XXXXXXXXXXXX ...]`.
  - type: `win` / `osx` / linux.
  - needPwd: `pwd` when a password is needed.
  - ver: integer (default 257). ver ≥ 280: commands go over UDP; ver ≥ 500: UDP framed (RMChunk); ver ≥ 530: chunk interval filled in.
  - The original reads these with `read()`, not `readFully()`. That's a bug.
- Password: send `cin` + %03d length + `md5hex(reverse(password)) + " 240"`.
  - Reply: `cin` + 3-char length + `success` / `fail`.
  - Old servers (ver ≤ 256) compare the plain password to serverPwd.
- Commands for ver < 280 are written raw to TCP.

## Commands (text)
- Each command is a 3-letter group + `%3d` length + body.
  - `mos`: `m dx dy` (ints), or `m %.4f %.4f` when ver ≥ 530 or high precision; `5R l d` / `5R l u` / `r` / `m` (button down/up); `1c` (click); `2rc` (right click); `3w N` (scroll: 0 / 1 = down / up? plus 2 / 3 = horizontal); `b N` (track speed); `s N` (scroll speed); `5m 0 0`.
  - `key`: a key name (`RTN`, `BAS`, `LF`, `RT`, `UP`, `DW`, `esc`, `F1`…, `home`, `end`, `pageup`, `pagedown`, `delete`, `insert`, `tab`…).
    - `[kld]key[*]mod[*]mod`: combination.
    - `[ras]` + (char ^ 53): one typed character.
    - `[noe]text`: a UTF-8 text chunk of up to 994 bytes. The length counts bytes + 5.
  - `gtf  2 5` / `6` / `7` / `8`: gestures (zoom, etc.).
  - `web`, `swr` (status window request), volume.
- UDP payload: clientPassword (plain) + command bytes, sent to ip:1978.

## RMChunk frame (ver ≥ 500, little endian, 38-byte header)
`0x23 | f32 3.0 | i32 chunkId | f32 intervalSec | 8B (f64 now/1000 ^ key) | i32 rand | i32 rand | u8 (key ^ 53) | 8B (mainKey ^ key) | payload ^ mainKey[i % 8]`
- key and mainKey bytes are random 1..255. chunkId increments per packet; the interval is seconds since the previous packet.
- The server rejects frames whose timestamp is more than 300 s from its own clock (decodeUDP).

## Wake on LAN
- A magic packet to UDP port 9, using the MAC from `mac=` in SIN.

## Bluetooth (BLE)
- The server advertises service `D74BF424-F0B5-4956-8AC4-62527D43154A`, with one characteristic `3D2D0633-0632-4F1C-839E-9587B8234A8E` (write + notify). The device name is the computer's name.
- The client connects, asks for an MTU of 185 and high connection priority, then turns on notifications (CCCD 0x2902).
- Once notifications are on, the client writes `HELLO Android 1.0`.
- The server notifies `SIN` + 3-char length + `type needPwd serverPwd ver key`. The 5th field is the Bluetooth key.
- The password exchange is the same as over TCP; its reply notifies as `cin  7success` / `cin  4fail`.
- Commands are written to the characteristic as password + command. From ver 500 each write is framed:
  `0x23 | f32 3.0 | payload[i] ^ key[i % len(key)] ^ "abcsxdeg4"[i % 9]` (little endian).

## Now playing (server → phone)
- Newer servers send UDP to the phone's port 2009, framed like the commands (the 38-byte header). Payload: `snp` + JSON `{"state":"playing"|"paused"|…,"app","title","artist"}`, or `swi` + JSON (the window in front).
- `swr  0` asks the server to send the current state.
