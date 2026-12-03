# My Cards

An Android app for loyalty cards where every card looks the way you want: your own colour or your own image.

<p>
  <img src="docs/screenshots/home.png" width="24%" alt="Your cards, in groups">
  <img src="docs/screenshots/card.png" width="24%" alt="A card at the till">
  <img src="docs/screenshots/new-card.png" width="24%" alt="Adding a card">
  <img src="docs/screenshots/edit.png" width="24%" alt="Editing a card">
  <img src="docs/screenshots/crop.png" width="24%" alt="Cropping your own image">
  <img src="docs/screenshots/colour.png" width="24%" alt="Picking a colour with a live preview">
  <img src="docs/screenshots/card-qr.png" width="24%" alt="A card with a QR code">
  <img src="docs/screenshots/widget-settings.png" width="24%" alt="Card grid widget settings">
</p>

<sub>Sample cards are fictional. Screenshots come from the <em>Screenshots</em> workflow, which runs the app in an emulator.</sub>

- **Add cards** by typing them in, with the camera one tap away. The camera reads the barcode by itself, or take a photo with the shutter button; that photo can also become the card's image. You can also pick a photo or screenshot from your gallery.
- **Barcode type is detected for you**: exact when scanning, guessed from the number when typing (EAN-13/EAN-8/UPC-A by check digit, otherwise Code 128). You can always pick it yourself.
- **Store suggestions** while typing the name fill in the name and a matching colour.
- **Make them yours**: choose a colour or your own image (a photo, or a section of a screenshot) and crop it with drag and pinch, up to 10× zoom. Only the cropped image is stored, to save space. With an image the name is optional, and you can hide it from the card face. Text colour adapts automatically.
- **Groups** like “Groceries” or “DIY”: filter with the chips above your cards, long-press a group to rename it, delete it or put it on your home screen.
- **Notes** for things like a PIN, member number or expiry date, shown under the barcode.
- **At the till**: the barcode is shown big, pixel-sharp, with full screen brightness.
- **Home screen**
  - *Card* widget: one card, tap to show its barcode. Add it from the card screen (“Put this card on home screen”) or from the widget picker.
  - *Card grid* widget: all your cards or one group, 2/3/4 per row (or automatic from the widget's width), with or without a title bar. Long-press the widget to change these later. Place one per group if you like.
  - Long-press the app icon for your 4 most used cards.
  - Quick Settings tile that opens your favourite card.
- **Private**: everything is stored on the phone only. The app has no internet permission and Android cloud backup is off. Use *Export backup* to save a file when you switch phones.

## How it's built

```
core/       Rust: cards + SQLite storage, barcode rendering & decoding (rxing),
            background cropping, backups. Exposed to Kotlin with UniFFI.
android/    Kotlin + Jetpack Compose UI, CameraX, Glance widgets, Quick Settings tile.
```

Live scanning sends each camera frame's greyscale plane to Rust (`decode_luma`), so the barcode decoding is Rust as well.

## Getting the app

Every push to `main` builds an APK on GitHub Actions and attaches it to the **Latest build** release. Open that release on your phone and install `my-cards.apk`. You'll need to allow installs from your browser the first time.

The APK is signed with the key in `android/app/debug.keystore`, so newer builds install over older ones without losing your cards. (The app id is still `nl.steefyo.mywallet` from before the rename to My Cards, for the same reason.)

## Building locally

Requirements: Rust (with `rustup target add aarch64-linux-android`), [`cargo-ndk`](https://github.com/bbqsrc/cargo-ndk) (`cargo install cargo-ndk`), Android Studio (or the SDK plus an NDK, with `ANDROID_NDK_HOME` set).

```sh
cd core && cargo test          # Rust tests
cd ../android && ./gradlew installDebug
```

Gradle compiles the Rust core for arm64 and regenerates the Kotlin bindings automatically before each build.
