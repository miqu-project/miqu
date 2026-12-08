# `miqusunset`

Automatic solar and schedule-based night-light daemon for `miquland`.

## Overview

`miqusunset` computes sunrise and sunset transitions (either astronomically via NOAA solar equations from `latitude`/`longitude`, or from fixed local `sunrise_time`/`sunset_time`) and drives `miquland`'s native Planckian gamma engine via `miquctl gamma`.

- **Zero idle CPU**: Uses a `CLOCK_REALTIME` `timerfd` (`TFD_TIMER_CANCEL_ON_SET`) so it sleeps until the exact next transition and automatically re-evaluates after suspend/resume or clock changes.
- **Zero-config out of the box**: Falls back to `/usr/share/miqusunset/miqusunset.conf` when `~/.config/miqusunset/miqusunset.conf` does not exist.
- **Live config reload**: Watches its config directory via `inotify` (with 200ms debounce) and supports `SIGUSR1` for synchronous reload.

## Usage

```bash
miqusunset                  # Run daemon
miqusunset --init-config    # Create ~/.config/miqusunset/miqusunset.conf
miqusunset --status         # Print computed sunrise/sunset, phase, and target Kelvin
miqusunset --once           # Apply current scheduled temperature once and exit
miqusunset -d               # Run with verbose debug logging
```
