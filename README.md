<p align="center">
  <img src="https://raw.githubusercontent.com/miqu-project/.github/main/assets/logo.png" alt="Miqu Project Logo" width="180" />
</p>

<h1 align="center">Miqu Desktop Ecosystem</h1>

<p align="center">
  <b>Unified monorepo for the Miqu Wayland desktop environment, shared C++20 UI toolkit, shell suite, desktop apps, and Android companions.</b><br>
  Website: <a href="https://miqu-project.github.io"><b>miqu-project.github.io</b></a> &bull; Documentation: <a href="https://miqu-project.github.io/docs.html"><b>miqu-project.github.io/docs.html</b></a>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Desktop-C%2B%2B20-blue?style=flat-square" alt="C++20" />
  <img src="https://img.shields.io/badge/Display-Wayland%20Native-orange?style=flat-square" alt="Wayland Native" />
  <img src="https://img.shields.io/badge/Toolkit-miqutoolkit-purple?style=flat-square" alt="miqutoolkit" />
  <img src="https://img.shields.io/badge/Android-Java%20%2B%20Material%203-emerald?style=flat-square" alt="Android Java Material 3" />
  <img src="https://img.shields.io/badge/Build-CMake%20%2F%20Ninja-red?style=flat-square" alt="CMake Ninja" />
</p>

---

### What is Miqu?

Miqu is an independent, modular desktop and mobile ecosystem built on Arch Linux. It pairs a custom `wlroots` + `scenefx` Wayland compositor (`miquland`) with a standalone C++20 UI framework (`miqutoolkit`), reusable native libraries (`shared/`), a 17-component Wayland shell suite (`shell/`), 11 first-party desktop applications (`apps/`), and 10 active Android companion apps (`mobile/`).

Every layer stays **plug-and-play**: `miquland` does not depend on `miqutoolkit`, and `miqutoolkit` apps run natively on Sway, Hyprland, Niri, or River. Optional integrations (such as OCR, voice synthesis, clipboard persistence, and LAN sync) degrade gracefully when absent.

---

### Quick Start

#### 1. Build & Install the Full Desktop Ecosystem
```bash
git clone https://github.com/miqu-project/miqu.git
cd miqu
sudo ./install.sh
```

#### 2. Local Developer Build (Unprivileged)
```bash
./install.sh    # compiles into build/ without touching /usr or /etc
```

Selective subsystem builds pass straight through to CMake:
```bash
./install.sh -DBUILD_COMPOSITOR=OFF -DBUILD_SHELL=OFF
```

#### 3. Complete Uninstallation
```bash
sudo ./uninstall.sh
```

---

### Ecosystem Overview

| Subsystem | Path | Count | Summary |
| :--- | :--- | :---: | :--- |
| **Compositor** | [`miquland/`](miquland/) | 1 | Dynamic tiling Wayland compositor (`wlroots` + `scenefx`), GPU blur, animations, and `miquctl` IPC. |
| **UI Toolkit** | [`miqutoolkit/`](miqutoolkit/) | 1 | Shared C++20 Cairo/Pango framework with RAII safety, animator, full widget library, and inotify theme reload. |
| **Shared Libraries** | [`shared/`](shared/) | 11 | [`crossplatform/`](shared/crossplatform/) (`miqupdf`, `miquvoice`, `miquonnx`, `miquai`, `miqulocation`) and [`desktop/`](shared/desktop/) (`miquproc`, `miquwifi`, `miqubluetooth`, `miquaudio`, `miqubacklight`, `miqubattery`). |
| **Desktop Shell** | [`shell/`](shell/) | 17 | `miqubar`, `miqubg`, `miquclip`, `miqucolorpicker`, `miqudesk`, `miqudm`, `miquidle`, `miqulauncher`, `miqulock`, `miqunotify`, `miquoverview`, `miqupolkit`, `miqupower`, `miqusession`, `miqushot`, `miqusunset`, `xdg-desktop-portal-miqu`. |
| **Desktop Apps** | [`apps/`](apps/) | 11 | `miquarchive`, `miqucalc`, `miqufiles`, `miqugallery`, `miqumusic`, `miqunotepad`, `miqupaint`, `miqureader`, `miqusettings`, `miqusync`, `miquthalamus`. |
| **Android Apps** | [`mobile/`](mobile/) | 10 | Java + XML Views (Material 3): `services`, `thalamus`, `gallery`, `miqusync`, `miqupass`, `Watch`, `reader`, `recitation`, `news`, `doctor`. |

---

### Monorepo Structure

```
miqu/
├── miquland/           # Wayland compositor & miquctl IPC CLI
├── miqutoolkit/        # Shared C++20 UI framework & miqutoolkit-cli
├── shared/
│   ├── crossplatform/  # Desktop + mobile libraries (miqupdf, miquvoice, miquonnx, miquai, miqulocation)
│   └── desktop/        # Linux/desktop-only backends (miquproc, miquwifi, miqubluetooth, miquaudio, miqubacklight, miqubattery)
├── shell/              # 17 Wayland shell components, daemons & XDG portal
├── apps/               # 11 standalone native desktop applications
├── mobile/             # 10 active Android apps + ML & dataset pipelines
├── CMakeLists.txt      # Root CMake orchestrator (in-tree linking)
├── install.sh          # Master unprivileged-build / privileged-install script
├── uninstall.sh        # Complete system uninstaller
├── AGENTS.md           # Authoritative architectural contracts & standards
└── README.md
```

---

### Configuration & Design Doctrine

- **Two-Tier Config**: Every binary works out of the box from `/usr/share/<app>/<app>.conf`. Run `<app> --init-config` to generate `~/.config/<app>/<app>.conf` with safe timestamped backups.
- **0.0% Idle CPU**: Compositor, daemons, and apps sleep cleanly inside event loops (`wl_event_loop`, `poll`, `eventfd`) with zero busy polling.
- **Live Decoupled Theming**: Edit `~/.config/miqutoolkit/miqutoolkit.conf` (or switch palettes in `miqusettings`) and every running app reloads instantly via inotify.
- **Dual Input Parity**: Full keyboard navigation and pointer/touch ergonomics across shell and apps.

<p align="center">
  <sub>Full documentation, IPC specs, and screenshots: <a href="https://miqu-project.github.io"><b>miqu-project.github.io</b></a></sub>
</p>
