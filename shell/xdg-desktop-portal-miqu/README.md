# xdg-desktop-portal-miqu

Native `xdg-desktop-portal` D-Bus backend rendering file choosers directly with `miqutoolkit` so dialogs match your active Miqu theme and typography.

## Features

- Implements `org.freedesktop.impl.portal.FileChooser` (version 4) over `sd-bus`
- Event-driven `poll()` loop with 0.0% idle CPU and clean `POLLERR|POLLHUP|POLLNVAL` teardown
- Common MIME type filters (`audio/mpeg`, images, documents, archives, etc.) and `Escape` cancellation
- Installs `miqu.portal`, `org.freedesktop.impl.portal.desktop.miqu.service`, and `xdg-desktop-portal-miqu.service`

## Portal Configuration

Set `org.freedesktop.impl.portal.FileChooser=miqu` in `~/.config/xdg-desktop-portal/miquland-portals.conf` while keeping `ScreenCast=wlr` and `Screenshot=wlr` for capture.
