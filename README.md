# Flit for Android

FLIT's Android SDK. It collects what your app can say about the device, exchanges it for a short-lived **visit token**, and your server attaches that token to the event it asks FLIT about.

Kotlin, no run-time dependencies, Android 5 (API 21) and later.

## Install

The library is built from this repository by [JitPack](https://jitpack.io). Add JitPack to the repositories in `settings.gradle.kts`:

```kotlin
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io")
    }
}
```

and the library to your app:

```kotlin
dependencies {
    implementation("com.github.Fraud-killer.flit-android:flit:0.3.0")
}
```

The library declares the `INTERNET` permission and nothing else.

## Use

Collect just before the moment you want judged: a login, a password reset, a payout. It makes a network request, so call it off the main thread.

```kotlin
suspend fun visitToken(context: Context): String? = withContext(Dispatchers.IO) {
    try {
        Flit.collect(context, "flit_pk_…").token
    } catch (error: FlitException) {
        // Never stop a customer because collection failed. FLIT still
        // decides without a token, with less to go on.
        null
    }
}
```

From Java: `Flit.collect(context, "flit_pk_…").getToken()`, on a background thread.

Send the token to your own server with the request, and your server passes it on as `visit_token`. The key is your application's collection key, `collect_key` in the answer to signing up. It is safe to ship in an app; it authorises nothing. A token lasts 30 minutes.

## Passkeys (optional module)

For applications with FLIT passkey step-ups set up. The `flit-passkeys` module
runs the device's half on Google's Credential Manager (Android 9+):

```kotlin
implementation("com.github.Fraud-killer.flit-android:flit-passkeys:0.3.0")
```

```kotlin
// Adding one: `options` from your server (POST .../passkeys/registrations)
val credential = FlitPasskeys.register(activity, options)   // send to your server to finish
// A step-up: the decision's challenge `session`
val response = FlitPasskeys.assert(activity, session)       // send to your server to verify
```

Add the app to your policy's passkey `origins` as
`android:apk-key-hash:<base64url SHA-256 of the signing certificate>`, and serve
`/.well-known/assetlinks.json` on your `rp_id` with the
`delegate_permission/common.get_login_creds` relation for the app.
`FlitPasskeyException.reason` says why a prompt gave no answer: `CANCELLED`,
`NO_PASSKEY`, `INVALID_OPTIONS` or `FAILED`.

## Liveness (optional module, beta)

For applications using FLIT's built-in liveness check. The capture runs in
the `flit` library; the `flit-liveness` module adds the front camera, on
CameraX (Android 5+). It declares the `CAMERA` permission; ask for it at run
time before the capture.

```kotlin
implementation("com.github.Fraud-killer.flit-android:flit-liveness:0.3.0")
```

```kotlin
// On the main thread, with the camera permission granted
val camera = CameraFrameSource(context, lifecycleOwner, previewView)

// Then off the main thread. `session` is the decision's challenge `session`, from your server.
FlitLiveness.run(context, session, camera, integrity = playIntegrity) { prompt, _ ->
    runOnUiThread { show(prompt) }   // center, left, right, up, closer ("left" is the person's own left), then done
}
camera.close()
// Your server hears the verdict by webhook, or when it verifies the challenge.
```

With `integrity` (the `flit-play-integrity` provider) and your package named
in FLIT's attestation settings, every step's frames carry a Play Integrity
token over them, and the result is `assurance: attested` when Google
recognises the app and vouches for the device. Otherwise it is `web`, the
same as from a browser. Any `FrameSource` that returns upright, unmirrored
JPEGs can stand in for the camera. `LivenessException.Refused.reason` carries
FLIT's reason, such as `reference_required`.

## What it sends

Coarse values and hashes, and nothing that names the owner:

| Signal | What it is |
|---|---|
| `os_version`, `model`, `manufacturer` | "14", "Pixel 8", "Google". |
| `install_id` | Android's id **hashed together with your package name** on the device. FLIT cannot turn it back, or link it to another app. |
| `screen`, `cpu_count`, `memory_mb` | Width, height and density; processor count; memory. |
| `languages`, `timezone`, `utc_offset_minutes` | The phone's settings. |
| `integrity` | What the SDK noticed: `jailbroken` (rooted), `emulator`, `debugger`, `hooking`, `cloned_app`. |

It does not read the advertising id, contacts, photos, location or installed apps, and asks the customer for no permission.

## What the integrity flags are worth

They are your app's own observations. A rooted phone or an emulator reports itself, which is most of what you will meet. A modified copy of your app can report whatever it likes. Treat them as evidence FLIT weighs with everything else, not as proof. Proof is the next section.

## Attestation

Google's Play Integrity proves a request came from a build of your app that Play distributed, on a device Google vouches for.

1. In Play Console, link a Google Cloud project to your app and enable the Play Integrity API in it.
2. Create a service account in that project and give FLIT its JSON key, with your package names (the console, or `attestation.android` on the policy endpoint).
3. Add the second library, which brings Google's Play Integrity library with it and needs Android 6 (API 23):

```kotlin
dependencies {
    implementation("com.github.Fraud-killer.flit-android:flit:0.3.0")
    implementation("com.github.Fraud-killer.flit-android:flit-play-integrity:0.3.0")
}
```

4. Make one provider for the life of the app, and pass it to every collection:

```kotlin
val playIntegrity = PlayIntegrity(context, cloudProjectNumber = 123456789012)
playIntegrity.warmUp()   // once, early, off the main thread: takes a few seconds

val visit = Flit.collect(context, "flit_pk_…", integrity = playIntegrity)
```

It costs one extra request to FLIT per collection and a few hundred milliseconds from Play. It never fails a collection: with no Play Store, or Google out of reach, the visit is collected without a proof and FLIT records that.

`visit.attestation` is what FLIT made of it: `"verified"`, `"failed"`, `"absent"` or `"unchecked"`. Use it for logs while setting up, and decide nothing on it in the app. `"unchecked"` usually means FLIT could not sign in to Google with the service account.

The core `flit` library still depends on nothing of Google's. If you get tokens another way, implement `IntegrityTokenProvider` yourself: it is one method that returns a standard-request token for the request hash it is given.

This path compiles against Google's library in CI. It has not yet run on a physical phone or against Google's servers.

## Your server's `user_agent`

Send the user agent your server received from the app as usual. An app's is its networking library's (`okhttp/4.12.0`), which FLIT would otherwise read as a script. The visit token is what tells FLIT it is your app.

## Tests

```bash
./gradlew :flit:testDebugUnitTest
```

Needs JDK 17 and the Android SDK. The wrapper fetches Gradle 8.9.

## Licence

MIT. See [LICENSE](LICENSE).
