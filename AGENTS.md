# TimeLens workspace conventions

- Use the existing Android_Emulator AVD (Android Emulator, backed by TimeLensFast.avd) for Android testing. Run temporary tests with -read-only -no-snapshot. Do not create additional AVDs or wipe the user's emulator. Target the test serial explicitly in adb commands.
- Put finished EXEs and APKs in the root release/ folder on every build, including local-only builds. Keep debug, preview and unsigned builds clearly suffixed. When signing separately, verify the package and certificate before copying the signed APK to its canonical name. Keep release files and signing material out of Git.
- Keep the tracked tests/ sources. Remove disposable build products and test captures after verification.
