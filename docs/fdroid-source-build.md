# F-Droid source builds

`scripts/fdroid-source-build.py` separates network preparation from the offline
source build. It requires the pinned Core checkout, Rust, NDK and four Android
ABIs. Guard also builds its pinned Go source before compiling Tor transports.

The Guard recipe declares I2pd as a separate Git srclib at the revision in
`third_party/i2pd.version` and exports `I2PD_SOURCE_DIR` in both preparation and
build phases. Preserve that checkout's Git identity: a vendored copy without its
own revision can inherit the application's commit time and change I2pd's
embedded build timestamp.

Stock F-Droid removes the signing configuration from `app/build.gradle.kts`.
`config/fdroid-signing-source-projection.json` records the before and after
checksums for build 182. The Maven attribution check accepts the recorded
transformation and verifies the dependency graph, archives and notices.

The compiled-source revision and canonical legal snapshot identify the original
reference material. Their native checksums describe those reference binaries.
Host-specific linker output can differ between Darwin and Linux. A source build
records its own checked output hashes and verified Core source commit; it does
not relabel that output as the reference producer.

The VPN source helper verifies the normal producer manifest, exact feature set,
all four output paths, their hashes and ELF identities. The normal Core build
also runs its page, JNI export and host-path gates. Guard records both normal
Core and Sentinel source outputs, and validates their source/lock identities
when generating legal assets. Canonical notice files remain unchanged reference
attribution; `SOURCE-BUILD.json` identifies the actual source-built native files.

Guard runs the pinned Core/Sentinel source-build scripts before starting the
Gradle JVM. During normal assembly, both native-preparation tasks verify the
source provenance, locks, all eight JNI hashes and ABI identities against those
fresh outputs. This keeps Rust fat LTO and the Kotlin compiler in separate memory
phases without importing donor JNI libraries or omitting native verification.
The source outputs stay in a separate staging directory. Each preparation task
checks and copies them after Gradle cleans its declared output files.
Dependency-prefetch tasks resolve each project's configurations inside that
project's own task so parallel Gradle execution holds the correct project locks.

The Guard recipe removes the two test DEX fixtures and the prebuilt I2pd,
Lyrebird and Conjure binaries for every ABI. It copies the pinned Core
`Cargo.lock` into the source root for the archived `void` manifests. Prebuild
runs `:app:generateReleaseLocaleConfig` with network access to cache AAPT2
before offline assembly. Source and APK scanning cover the resulting build.

Reproducibility requires an independent source-built reference from the same
Linux toolchain. Sign that reference with the canonical release certificate,
then run an ordinary F-Droid source build and the official
`fdroidserver.common.verify_apks` comparison. Successful source compilation alone
does not establish APK reproducibility, runtime qualification or publication.

Caller-supplied `CARGO_HOME` and `CARGO_TARGET_DIR` are retained. Otherwise the
helper uses the user's Cargo home and a sibling dependency-cache target folder;
it does not require writable `/out` or `/target` directories on a build server.

The Guard repository includes `scripts/fdroid-prefetch-publisher-inputs.py` for the online prebuild. Recipes for versions containing this script invoke it directly and omit the older fdroiddata patch that created it. The Gradle prefetch resolves the release KSP task's tool classpath and checks it again offline in the same cache before the native and Android builds.
