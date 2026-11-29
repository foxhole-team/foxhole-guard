# Optional router setup integration test

`app/src/routerLabTest/kotlin` is intentionally outside the normal Android unit-test source set. Normal unit tasks do not discover this test, report it as passed, or require a lab fixture. The explicit init script below adds it only for a dedicated integration run.

The test performs real SSH installation, TLS certificate pinning, initial PIN setup, pairing and authenticated provisioning/settings calls against one disposable stock OpenWrt router. It checks the default auto-update ON, explicit OFF, Settings readback and reentry without policy overwrite. Both scenarios need a fresh guest.

Only Android network selection and fresh-board endpoint reachability are adapted to fixed loopback forwards. SSH, TLS, the installer, API and provisioner remain the production implementations. This test does not establish physical Wi-Fi, Compose UI, WAN tunnel or firmware-upgrade acceptance.

## Requirements

Use an isolated, explicitly owned disposable router fixture and the existing verified toolchain/dependency cache. Never target a production router or saved owner credentials. The private fixture must be a regular nlink1 file0600 inside a directory0700. Its fixture identifier must match the environment variable. It supplies synthetic passwords/PIN, the observed SSH key digest, loopback forwarding ports, the actual guest-observed peer address and the selected initial auto-update choice.

The guest must expose normal SSH and management HTTPS, have functional package-publisher access, and provide genuine peer/ARP evidence for default phone registration. Reset its disposable overlay between the default-ON and explicit-OFF runs. No source scanner, TLS/signature verification or backend policy check may be disabled for the test.

## Run

Supply the private fixture path and identifier through the environment. Do not put fixture contents or a password/PIN on a command line or in source control.

```sh
export FOXHOLE_ROUTER_LAB_FIXTURE=/path/to/private-fixture.json
export FOXHOLE_ROUTER_LAB_FIXTURE_ID=ACTUAL_EPHEMERAL_FIXTURE_ID
./gradlew :app:testDebugUnitTest \
  --tests com.foxhole.guard.router.RouterDefaultSetupLabTest \
  --init-script scripts/router-default-lab.init.gradle \
  --no-daemon --max-workers=1 --offline --dependency-verification=strict
```

The identifier is generated for the disposable fixture; it is not an artifact hash. The test source pins the qualified public package release and checksum manifest. Change those pins only as part of a reviewed test update.

An explicit lab invocation fails when its fixture inputs are absent or invalid. A normal unit invocation omits the init script and does not include this integration class at all. Keep actual runtime evidence separate from ordinary unit-test results and from host-only metadata validator tests.

## Optional locked publisher snapshots

The prepared release currently lacks147 upstream APK mirror files while its immutable signed checksum manifest already binds them. Their original upstream revisions can disappear. An explicit `publisherMirrorDescriptor` in the owned private fixture may therefore route only those147 exact GitHub snapshot URLs to a loopback HTTPS mirror of the qualified original bytes. The dedicated test client trusts only that mirror certificate and verifies its loopback SAN; all other requests keep the normal public client. No authorization/cookie header is forwarded. Package/index, size, checksum and native signature checks remain the production implementations.

This boundary proves installation from exact locked publisher inputs, not availability of missing public GitHub assets. Keep the mirror key outside repositories and all fixture/ops data untracked. Ordinary tests and release APKs do not include this source set. Never report this local artifact transport as a completed public delivery repair.


## Fresh FLASH extraction accounting

A compact catalog platform may declare a manifest-bound `freshInstallAccounting` asset. This capability is separate from installation version/target/kernel qualification and is restricted to FLASH. Pairing an installed package does not use this installation catalog.

Selected-budget schema3, `compact-selected-budget-v2`, retains the complete signed package metadata, package/index/key closure and every archive verification. Its `installAccounting` section binds an exact installed-DB SHA256/size, the qualified APK3.0.5 profile and the clean already-installed package identities. Credit requires matching name, version, architecture and native SHA256-160 CID (`Q1` plus clean `S`). A missing or different package receives full extraction cost; dirty, ambiguous or colliding identities refuse credit. Signed `installedBytes` values remain unchanged. FLASH and uncompressed staging use only the additional extraction bytes; full compressed staging, runtime/backup terms and policy reserves keep their original values. Bounded private guard/snapshot storage is an added term.

Planning uses the existing authenticated SSH session and refuses an installed-state change after confirmation. The installer independently captures/recomputes the budget, verifies all signed inputs and rechecks the whole-DB SHA from a stock APK pre-commit hook under APK's native lock. The owner keeps the new hook and directory descriptors open for all three finite native calls. PID/start/boot, exact command, qualified factory config/hooks and path-to-held-FD identity checks protect each call. Post-commit observations form a SHA chain after actual native DB writes. They do not replace the final complete-package/readback checks. The temporary APK virtual package uses native SHA1 and receives no retention credit.

Every owned write requires real pre/post hook observations, unchanged selected/unrelated identities within its allowed phase and native success. Stock APK can omit a pre-hook for a null changeset; if this occurs for either later owned command, the driver refuses further progress rather than fabricating an event or adopting a new baseline. Qualify the exact three-command native behavior before enabling the profile. Missing events, unqualified hooks/config, extra extraction/removal/reinstall, changed DB or unproven cleanup stop the installation and retain private recovery state. Only the new owned hook can be removed after its native child is terminal. There is no outer native flock, APK fork, reserve reduction or RAM fallback.

`RouterInstalledPackageSnapshotTest` and `RouterFreshInstallBudgetTest` cover the pure app model. Native pure-model tests do not prove APK lock, signals, OverlayFS descriptor lifetime, script execution, extraction behavior or physical-router installation. Those require an explicitly owned isolated native fixture before enabling a capability profile. The factory's distinct `factory-budget` action uses full conservative installed cost with no device snapshot or credit; it is never the apply/install path.
