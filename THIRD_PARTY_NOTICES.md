# Third-party notices

## BusyBox

Shizaki bundles the BusyBox multi-call binary as `libbusybox.so` (arm64-v8a,
armeabi-v7a, x86_64) so module scripts written for the Magisk/KernelSU/AxManager
format run in the same shell those managers provide: BusyBox ash with standalone
mode. The binaries are the ones from the Magisk project's official release
(Magisk v31.1, BusyBox v1.36.1.1), the same distribution AxManager carries.

BusyBox is free software licensed under the GNU General Public License, version 2.
The full licence text is available at https://www.gnu.org/licenses/old-licenses/gpl-2.0.txt

Corresponding source code:

- BusyBox: https://busybox.net/downloads/ (version 1.36.1)
- Magisk's BusyBox build configuration and patches: https://github.com/topjohnwu/Magisk

BusyBox is copyrighted by many authors between 1998 and 2015. It is distributed
here without warranty, under the terms of the GPL-2.0.
