# Keyboard & Mouse

A steadier remote touchpad and keyboard for computers running the **Remote Mouse** server (Windows, Mac and
Linux), with a media remote, Wake on LAN, quick switching between computers, and a Pebble remote.

It talks to the Remote Mouse server that's already on your computers, so there's nothing new to install on them.
How the server is spoken to is written up in [PROTOCOL.md](PROTOCOL.md).

## Why it connects more reliably

| The original app | Keyboard & Mouse |
| --- | --- |
| Looks for computers with one broadcast address worked out from the Wi-Fi | Broadcasts on every network the phone is on, and asks every address each computer has ever had directly, so computers on another subnet or router, and over **Tailscale**, are found |
| Reads the server's greeting hoping it arrives in one piece | Reads it in full, so a greeting split across packets no longer fails the connection |
| Remembers one address per computer | Remembers them all (home, wired, Tailscale, typed in) and tries them together; the first to answer wins |
| A connection that quietly dies stays "connected" | Asks the computer "still there?" every 2 s; after 7 s without an answer, or when the TCP session drops, a send fails, or the phone changes network, it reconnects by itself |
| Reuses one UDP socket forever, even after the phone changes network | Makes a fresh one with every connection |

## Features

- **Touchpad**: tap to click, tap-and-drag, two-finger scroll (both directions, natural on Macs, with momentum) and right-click, three-finger
  middle click, a scroll strip, and held left/middle/right buttons. Precise (fractional) movement on new servers.
- **Keyboard**: types with the phone's own keyboard; Ctrl/Alt/Shift/Win (or ⌘/Option on a Mac) for shortcuts;
  arrows, Home/End, PgUp/PgDn, F1–F12; everyday shortcuts for Windows or Mac.
- **Media and power**: play/pause, previous/next, volume (the phone's volume buttons work too), sleep, restart,
  shut down and sign out (each asks first).
- **Computers**: every computer with its status and how it's reached (Wi-Fi or Tailscale); one tap to switch from
  the remote's title; add one by address (a Tailscale address or MagicDNS name works from anywhere); Wake on LAN
  for computers that have announced their MAC address.
- **Bluetooth**: computers running Remote Mouse are also found over Bluetooth Low Energy ("Nearby by Bluetooth").
  A computer known both ways uses Wi-Fi, falls back to Bluetooth when Wi-Fi can't reach it, and moves back to Wi-Fi
  as soon as it answers again.
- **Stay connected in the background**: a notification with play/pause and volume.
- **Quick Settings tiles** for opening the remote as fast as possible: *Touchpad*, *Type* (keyboard already up), *Media remote* and *Play/Pause* (works without opening the app). The connection starts the moment you tap. Long-press a tile for the list of computers; long-press the app icon for the same shortcuts.
- **Pebble**: the watchapp in `watch/` — Up/Select/Down for volume and play/pause, hold for next/previous; hold
  Select for slides (previous/next, Space, hold Up for Esc).

## Building

- `android/`: builds in GitHub Actions on every push; the unsigned bundle and APKs go to a draft release
  `build-v<version>` and are signed outside CI.
- `watch/`: built with the Pebble SDK in GitHub Actions; the `.pbw` goes to a draft release `watch-v<version>` and
  screenshots from every emulator to the `screens` branch.

Not affiliated with Remote Mouse. Google Sans Flex is under the SIL Open Font License (`licenses/`).
