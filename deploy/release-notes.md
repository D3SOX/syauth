Approve Linux authentication on Android with a fresh strong biometric.

## Changes since 0.3.1

This release fixes a local privilege escalation. In 0.3.1 and earlier, `pam_syauth` granted access as soon as the desktop user's daemon socket answered "ok", and it trusted the phone key stored in `/var/lib/syauth`, which that user owns. Any process running as the desktop user could fake the daemon or swap the key and get root through `sudo` without a prompt. Update the desktop and the phone together.

- **PAM verifies the phone's signature itself.** PAM creates the challenge and grants access only for an Ed25519 signature over exactly that challenge, made with a key listed in the root-owned `/etc/syauth/trusted/<user>`. A fake daemon can block phone authentication but not complete it.
- **The phone shows what you approve.** The fingerprint prompt names the computer, PAM service, user, terminal, and command, for example "sudo for nico" and `sudo pacman -Syu`, and the signature covers that text. A request too long to show in full falls back to the password. Face unlock needs a tap before it signs.
- **New `syauth trust` and `syauth untrust` commands.** `syauth pair` adds the phone to the trust file through `sudo`, and `syauth revoke` removes it. `syauth doctor` lists paired phones that PAM does not trust.

**Upgrading:** PAM ignores phones paired with 0.3.1 or earlier until you pair them again with `syauth pair --force`. Until then it falls back to the password. Install the 0.4.0 APK as well; older apps ignore the new requests.

The APK is signed with the same fork key as 0.3.1 and updates it in place.

## Release contents

- Native desktop DEB, RPM, and Arch packages and Linux archives for x86_64 and ARM64.
- Signed Android companion with four native ABIs and a published signing certificate.
- Illustrated documentation: https://d3sox.me/syauth/
- Installer: `curl -fsSL https://d3sox.me/syauth/install.sh | sh`

Packages install the CLI, PAM module, presence daemon, and user service. They do not enable PAM or start the service automatically. Follow the installation guide to prepare storage, pair the phone, select a PAM policy, and test your recovery method.

Linux requires glibc 2.36+; supported package paths include Debian 12+, Ubuntu 24.04+, and current Fedora/openSUSE/Arch systems. Android signing requires Android 13+ and a supported Ed25519 Keystore implementation, despite the APK's lower installation minimum.

This release comes from the [D3SOX/syauth](https://github.com/D3SOX/syauth) fork. See [fork changes](https://d3sox.me/syauth/fork/). Verify downloads against the SHA-256 digest GitHub shows for each asset. `release.json` records the source commit and artifact sizes. The Android release certificate SHA-256 fingerprint is `F8:9A:79:07:DF:39:0C:A3:E2:A8:1B:82:48:BC:AA:C4:5A:A6:38:AE:5B:01:31:CE:13:BE:2E:8F:93:55:51:3E`. It differs from the upstream release key, so replacing an upstream or debug APK requires uninstalling it and pairing again.

Read the documented security boundaries before enabling PAM: https://d3sox.me/syauth/explanation/security/
