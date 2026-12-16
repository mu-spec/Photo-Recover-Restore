# Android release signing — owner-managed local setup

Release signing is deliberately not provisioned by the repository. The Gradle build reads an owner-managed `android/key.properties` and an existing owner keystore. There is no debug-signing fallback. Debug builds do not require or read production signing material.

## Use the existing authorized signing identity

Do not generate, replace, rotate, or send a production key as part of this setup. Use only the keystore and alias already designated by the application owner. If no approved signing identity exists, stop and obtain the owner's separate decision through their secure release process.

1. In Windows PowerShell, open the repository and confirm the existing keystore/alias. Substitute the owner's real local path and alias; `keytool -list` prompts for the store password and does not create or modify a key:

   ```powershell
   Set-Location 'C:\path\to\Photo-Recover-Restore'
   $keystore = Join-Path $env:USERPROFILE '.android-signing\existing-owner-release.jks'
   keytool -list -keystore $keystore -alias 'EXISTING_OWNER_ALIAS'
   ```

2. Create/edit the ignored local configuration file:

   ```powershell
   notepad .\android\key.properties
   ```

   Enter the four values using the existing owner's credentials. Replace every placeholder locally; do not paste secrets into chat, source, shell commands, or Git:

   ```properties
   storePassword=REPLACE_WITH_EXISTING_STORE_PASSWORD
   keyPassword=REPLACE_WITH_EXISTING_KEY_PASSWORD
   keyAlias=REPLACE_WITH_EXISTING_OWNER_ALIAS
   storeFile=C:/Users/REPLACE_WITH_WINDOWS_USER/.android-signing/existing-owner-release.jks
   ```

   `storeFile` may be an absolute path or a path relative to the `android` directory. Forward slashes are accepted in a Windows properties file. Keep the keystore outside the repository where possible.

3. Restrict local file access. `key.properties` contains plaintext secrets, so store it only on an owner-controlled machine/account and use suitable local NTFS permissions. Example for a personal Windows checkout (run as the same account that performs the build):

   ```powershell
   icacls .\android\key.properties /inheritance:r /grant:r "$($env:USERDOMAIN)\$($env:USERNAME):(R,W)"
   ```

4. Confirm Git ignores the local file and that no credentials or keystore are staged:

   ```powershell
   git check-ignore -v android/key.properties
   git status --short
   git diff --cached --name-only
   ```

   The repository's `android/.gitignore` excludes `key.properties`, `*.jks`, and `*.keystore`. Keep any alternate keystore extension outside the repository. Never use `git add -f` for signing material.

5. Check that the required local fields and referenced keystore file are present. This task does not build an artifact or print secrets; it does not prove that passwords unlock the key or that the alias is authorized:

   ```powershell
   Push-Location android
   .\gradlew.bat :app:verifyReleaseSigning
   Pop-Location
   ```

6. Before any real release, the owner must still use the approved release process to sign and inspect the artifact and confirm the certificate fingerprint matches the established production identity. The source does not generate a key and does not fall back to a debug key. Debug assembly remains independent of `key.properties`.

## Failure behavior

Release packaging tasks (`preReleaseBuild`, `assembleRelease`, `bundleRelease`, and `packageRelease`) depend on the release-signing presence check. If the local file, required fields, or referenced keystore is missing, Gradle stops with an actionable `Release signing is required` error. When a configuration is present, that owner-configured release signing config is assigned to the release build type. Debug builds are not wired to the check and do not use the release config.
