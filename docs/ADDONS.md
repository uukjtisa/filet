# Writing an add-on for Filet

**Status:** the add-on API is being built. The names below are the ones it is built with. API
version 1 can still change until the first add-on, Filet Player Plus, ships; after that, version 1
is fixed.

## What an add-on is

An add-on is an APK that takes over one job in Filet. Each job an add-on can take over is an
**addon-dock**: an interface, Filet's own built-in implementation of it, and one owner inside
Filet that picks which one runs. An add-on implements the interface, and Filet does the rest.

- **It runs inside Filet's process, with Filet's permissions.** Your APK's own permissions don't
  apply to it.
- **It brings no screens, buttons or settings.** It changes what a job does, not how Filet looks.
  Turning it on and off, and removing it, happen in Filet's Add-ons tab.
- **When it is off, missing, or can't be loaded, Filet uses its built-in implementation.** The
  add-on's card in the Add-ons tab says why it isn't in use.
- **While it is on, it does the whole job.** If it fails on a file, Filet shows its normal failure
  line for that file. It does not quietly go back to its own implementation.

## Docks

| Dock | `META_DOCK` value | Interface | What it takes over |
|---|---|---|---|
| Player engine | `player-engine` | `PlayerEngineProvider` | Filet's player for music and video; reading whole tracks for beat maps and scratching; a track's tags |

Docks are added as more of Filet's jobs get them.

## The parts of an add-on

**1. Depend on `addon-api` as compile-only.** The module is `addon-api/` in this repository,
package `dev.niccc2007.filet.addon.api`, and its Javadoc is the reference for every call. Filet
supplies these classes at run time. If your APK bundles its own copy, Filet sees two different
copies of the interface and can't load your add-on.

```kotlin
dependencies {
    compileOnly(files("libs/filet-addon-api.aar"))
}
```

**2. Declare it in the manifest.** The keys are constants in `AddonApi`. The name and icon Filet
shows are your application's own `android:label` and `android:icon`.

```xml
<application android:label="@string/app_name" android:icon="@mipmap/ic_launcher">
    <meta-data android:name="dev.niccc2007.filet.addon.dock" android:value="player-engine" />
    <meta-data android:name="dev.niccc2007.filet.addon.api" android:value="1" />
    <meta-data android:name="dev.niccc2007.filet.addon.class" android:value="org.example.engine.Engine" />
</application>
```

**3. Write the entry class.** It must be public, with a constructor that takes no arguments, and it
must implement the dock's interface.

```kotlin
class Engine : PlayerEngineProvider {
    override fun getApiVersion(): Int = AddonApi.API_VERSION

    override fun prepare(context: Context): Boolean {
        System.loadLibrary("myengine")
        return true
    }

    override fun open(context: Context, source: AddonSource, out: PcmSink, events: PlayerEvents): EnginePlayer? = TODO()
    override fun openReader(context: Context, source: AddonSource): TrackReader? = TODO()
    override fun getTags(context: Context, source: AddonSource): TrackTags? = TODO()
}
```

## How the player engine dock works

- **Files come as an `AddonSource`.** `openFd()` opens a new, seekable descriptor for any file Filet
  can read: on the phone, shared by another app, or on a network drive read in place. You own each
  descriptor it returns and must close it. `getName()` gives the file name, for the extension.
  `getUri()` is set only for `http` and `https`, for an engine that streams those itself.
- **Never play sound yourself.** Write decoded PCM to the `PcmSink`: `setFormat` first (any rate,
  1 to 8 channels, `PCM_16` or `PCM_FLOAT`), then `write` interleaved frames. Filet's own sound
  chain runs after it, so the equaliser, effects, loudness, limiter and crossfade keep working.
  Volume and balance are Filet's. `pause`, `resume`, `flush` and `drain` are there for an engine
  that drives an audio output.
- **Video goes to the `Surface`** given by `setSurface`.
- **Report through `PlayerEvents`:** `ended()` at the end, `advanced()` when a track queued with
  `queueNext` starts with no gap, and `failed(kind, detail)`. The kind (`FAILED_FORMAT`,
  `FAILED_READ`, `FAILED_OTHER`) picks the line Filet shows.
- **Threads.** `prepare`, `open`, `openReader` and `getTags` are called on one thread the dock owns,
  and may block. `EnginePlayer`'s controls are posted to that thread in order.
  `getPositionMs` and `getDurationMs` can be called from any thread and must not block.
- **Whole tracks.** `openReader` returns 16-bit PCM in `TrackChunk`s, for beat maps and scratching.
  `getTags` returns the title, artist, album and cover.
- **Returning null** from `open`, `openReader` or `getTags` means the engine can't handle that file.
  Filet shows its failure line.

## Versions

- `AddonApi.API_VERSION` is the version of the contract. Your manifest declares the version you
  built with.
- If you built with a newer version than the Filet on the phone has, the Add-ons tab shows "Needs
  a newer Filet", and Filet keeps using its built-in implementation.
- When a new version ships, Filet keeps loading add-ons built for the previous one for at least a
  year. After that, their card says "Made for an older Filet".
- A new version only adds. When something has to change, the old call keeps working beside the new
  one until the previous version's year is up.

## Signing and trust

- Add-ons signed with Filet's own key are marked **Verified**.
- Yours is found on the phone and marked **Unverified**. It is used only after the person taps
  **Trust and use**, on a confirmation that says what an add-on can reach: all their files, and
  elevated access while that is on.
- Trust is kept for your signing certificate. An update signed with any other key is refused. Keep
  your key safe: with a new key, people have to trust your add-on again from scratch.
- Filet's Add-ons tab lists only Filet's own add-ons for download. People install yours the way you
  publish it, such as your own releases or an F-Droid repository. A page for others' add-ons is
  planned.

## Native code

- Ship the ABIs Filet runs as: `arm64-v8a` and `armeabi-v7a`, plus `x86_64` for emulators and
  Chromebooks.
- Keep native libraries extracted (`packaging { jniLibs { useLegacyPackaging = true } }`). Filet
  loads them by path from your installed APK.
- Load them in `prepare`, not in a static initialiser. That way a missing library shows on your
  card, instead of failing when the class loads.

## Licence

Filet is under GPL-3.0, and an add-on runs inside Filet's process, so the two form one program.
An add-on must be under a GPL-3.0-compatible licence and come with its source. That also means
anyone can read what an Unverified add-on does before trusting it. Filet Player Plus, for example,
is GPL-3.0 and is built on libVLC, which is LGPL-2.1-or-later.

## Trying it

Install your APK beside Filet and open the Add-ons tab. If your add-on isn't in use, its card says
why: not trusted yet, a version Filet doesn't load, a class that wouldn't load, or `prepare`
returned false.
