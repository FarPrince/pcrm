#!/bin/sh
# Builds the pcrm-desktop RPM into packaging/out/. Install it with: sudo dnf install packaging/out/noarch/pcrm-desktop-*.rpm
set -eu
here=$(cd "$(dirname "$0")" && pwd)
root=$(dirname "$here")
src=$(mktemp -d)
trap 'rm -rf "$src"' EXIT
cp "$root/desktop/pcrm_desktop.py" "$root/desktop/index.html" "$root/desktop/pcrm_control.py" "$root/README.md" \
   "$here/pcrm-desktop" "$here/pcrm-control" "$here/pcrm-desktop.service" "$here/80-pcrm-desktop.preset" \
   "$here/dev.pcrm.Control.desktop" "$here/dev.pcrm.Control.svg" "$src/"
tar -czf "$src/control.tar.gz" -C "$root/desktop" --exclude=__pycache__ control
rpmbuild -bb "$here/pcrm-desktop.spec" \
  --define "_sourcedir $src" --define "_topdir $here/.rpmbuild" --define "_rpmdir $here/out"
rm -rf "$here/.rpmbuild"
ls "$here"/out/noarch/pcrm-desktop-*.rpm
