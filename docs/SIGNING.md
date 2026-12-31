# Signing (Aurelio)

Aurelio (`com.medram.aurelio`) is signed with **the same key as Aurel Server** (MedRAM-RAM/Aurel, `docs/SIGNING.md` there).
No new key exists. The key file is never committed (`*.jks` and `keystore.properties` are git-ignored).

CI reads the same four secrets as Aurel Server, which must be added to this repository too
(Settings > Secrets and variables > Actions): `AURELSERVER_KEYSTORE_BASE64`, `AURELSERVER_KEY_ALIAS`,
`AURELSERVER_KEYSTORE_PASSWORD`, `AURELSERVER_KEY_PASSWORD`. Without the first one the release job fails on purpose.

Local release build: copy `keystore.properties.example` to `keystore.properties`, point it at the same `.jks`, run `./gradlew assembleRelease`.
