Name:           pcrm-desktop
Version:        1.0.0
Release:        8%{?dist}
Summary:        Personal CRM web app for the computer, synced with the phone
License:        LicenseRef-Proprietary AND Apache-2.0
BuildArch:      noarch

Source0:        pcrm_desktop.py
Source1:        index.html
Source2:        pcrm_control.py
Source3:        pcrm-desktop
Source4:        pcrm-control
Source5:        pcrm-desktop.service
Source6:        80-pcrm-desktop.preset
Source7:        dev.pcrm.Control.desktop
Source8:        dev.pcrm.Control.svg
Source9:        README.md
Source10:       control.tar.gz

BuildRequires:  systemd-rpm-macros
Requires:       python3 >= 3.11
Requires:       python3-pyside6
# the PCRM window is Qt Quick (material-3-expressive-qt); QML imports are not ELF dependencies
Requires:       qt6-qtdeclarative
Requires:       qt6-qtsvg
# The icon font (Material Icons Round, Apache-2.0) ships inside the package and only the PCRM window loads it:
# a system-wide copy overrides other apps' own copies and breaks their icons.
Requires:       hicolor-icon-theme
Requires:       git-core
Requires:       openssl
Requires:       libsecret
Requires:       xdg-utils

%description
PCRM keeps track of who you were in contact with, when, and on which channel; message text is
never read or stored. This package installs the local web app (http://127.0.0.1:8765/) as a
systemd user service that starts at login, and a small PCRM window in the applications menu
to turn it on or off, choose the GitHub repository or Syncthing folder, and enter the sync
passphrase.

%prep

%build

%install
install -Dpm 0644 %{SOURCE0} %{buildroot}%{_datadir}/%{name}/pcrm_desktop.py
install -Dpm 0644 %{SOURCE1} %{buildroot}%{_datadir}/%{name}/index.html
install -Dpm 0644 %{SOURCE2} %{buildroot}%{_datadir}/%{name}/pcrm_control.py
tar -xzf %{SOURCE10} -C %{buildroot}%{_datadir}/%{name}/
install -Dpm 0755 %{SOURCE3} %{buildroot}%{_bindir}/pcrm-desktop
install -Dpm 0755 %{SOURCE4} %{buildroot}%{_bindir}/pcrm-control
install -Dpm 0644 %{SOURCE5} %{buildroot}%{_userunitdir}/pcrm-desktop.service
install -Dpm 0644 %{SOURCE6} %{buildroot}%{_userpresetdir}/80-pcrm-desktop.preset
install -Dpm 0644 %{SOURCE7} %{buildroot}%{_datadir}/applications/dev.pcrm.Control.desktop
install -Dpm 0644 %{SOURCE8} %{buildroot}%{_datadir}/icons/hicolor/scalable/apps/dev.pcrm.Control.svg
install -Dpm 0644 %{SOURCE9} %{buildroot}%{_docdir}/%{name}/README.md

%post
%systemd_user_post pcrm-desktop.service

%preun
%systemd_user_preun pcrm-desktop.service

%files
%{_bindir}/pcrm-desktop
%{_bindir}/pcrm-control
%{_datadir}/%{name}/
%{_userunitdir}/pcrm-desktop.service
%{_userpresetdir}/80-pcrm-desktop.preset
%{_datadir}/applications/dev.pcrm.Control.desktop
%{_datadir}/icons/hicolor/scalable/apps/dev.pcrm.Control.svg
%doc %{_docdir}/%{name}/README.md

%changelog
* Wed Nov 25 2026 FarPrince - 1.0.0-8
- Web page follows the phone's Home, Recent, Tiers, People and contact page and fills wide screens
- Sticky contacts sidebar, larger dialogs, the phone's pill buttons and contact toolbar,
  and a phone-style picker for choosing people
- PCRM window skips Qt's QML disk cache so upgrades don't run a stale layout

* Mon Nov 23 2026 FarPrince - 1.0.0-7
- Ship the Material Icons Round font with the PCRM window instead of requiring material-icons-fonts,
  which clashed with other apps' bundled copies

* Mon Nov 23 2026 FarPrince - 1.0.0-6
- Recent page; runs of messages within 30 minutes shown as one entry
- App icon in the accent colour in the launcher, panel and window

* Mon Nov 23 2026 FarPrince - 1.0.0-4
- "Remind me to call or message": set, see and remove reminders the phone sends

* Mon Nov 23 2026 FarPrince - 1.0.0-3
- Batch tier and skip on People, log on a chosen day, Pending for tiered people only,
  several Instagram accounts, icons in the accent colour

* Mon Nov 23 2026 FarPrince - 1.0.0-2
- Icon matches the Android app

* Mon Nov 23 2026 FarPrince - 1.0.0-1
- First package: user service enabled at login, PCRM window (Qt Quick, M3E) to turn it on or off
