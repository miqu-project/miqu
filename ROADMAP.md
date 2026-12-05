# Miqu Roadmap

## 1. Finishing the Desktop Experience

Most of the core desktop is already built, including the window manager, bar, launcher, settings, lock screen, notifications, file manager, calculator, archive manager, notepad, gallery, music player, and paint. We are keeping Kitty as the terminal and keeping the existing icons and fonts.

Here is what is left to finish:

- **Drive mounting in Files**: Let the file manager mount, unmount, and safely eject USB drives and other disks instead of only showing drives that are already mounted.
- **Native system popups for apps (Portals)**: Handle screen sharing, screenshots, links, and theme settings natively so apps do not have to fall back to GTK or third-party tools.
- **Session manager (optional)**: Add a small background manager to restart core desktop services if one crashes and keep login/logout state tidy.
- **Password keyring (optional)**: Build our own password storage service later only if we want to stop relying on GNOME Keyring.

---

## 2. Cleaning Up the Codebase (Nirvana)

The project has grown very large, so we need to clean up repeated code and organize huge files before adding too much more.

- **Share common tools**: Move repeated logic for menus, background commands, file watching, and app-to-app messaging into one shared place in the toolkit so every app uses the same reliable code.
- **Split oversized files**: Break the largest multi-thousand-line files in the compositor, toolkit, settings, and file manager into smaller, focused files that are easier to read and maintain.
- **Keep config and app startup consistent**: Make sure every app and service follows the same config rules, supports creating its default config, and handles single-window launches properly.
- **Add basic safety tests**: Add simple automated checks for shared toolkit pieces so cleaning up code does not accidentally break existing features.
