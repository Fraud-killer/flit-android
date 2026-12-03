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
    implementation("com.github.Fraud-killer:flit-android:0.1.0")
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

They are your app's own observations. A rooted phone or an emulator reports itself, which is most of what you will meet. A modified copy of your app can report whatever it likes. Treat them as evidence FLIT weighs with everything else, not as proof. Google's Play Integrity is what proves a request came from your unmodified app on a genuine device, and this SDK does not use it yet.

## Your server's `user_agent`

Send the user agent your server received from the app as usual. An app's is its networking library's (`okhttp/4.12.0`), which FLIT would otherwise read as a script. The visit token is what tells FLIT it is your app.

## Tests

```bash
./gradlew :flit:testDebugUnitTest
```

Needs JDK 17 and the Android SDK. The wrapper fetches Gradle 8.9.

## Licence

MIT. See [LICENSE](LICENSE).
