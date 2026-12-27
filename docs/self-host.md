# Run Apni Gallery for your family

You need a Cloudflare account, Node.js 22.19 or newer, and Android Studio (or its SDK and a JDK 17+). The commands are for Linux and macOS. One server is for one family.

## 1. Server

R2 has to be turned on once in the Cloudflare dashboard. It asks for a payment method, even for the free 10 GB.

```sh
cd server
npm install
npx wrangler login
npx wrangler r2 bucket create apni-gallery --update-config=false
npx wrangler d1 create apni-gallery --update-config=false
cp wrangler.example.jsonc wrangler.jsonc
```

Put the `database_id` it printed into `wrangler.jsonc`, then:

```sh
npm run deploy
```

The first time, Cloudflare asks you to choose a `workers.dev` name. It then prints your address, like `https://apni-gallery.your-name.workers.dev`. Save it as the only line of `server/server-url.txt`; backups and upload links use it.

`STORAGE_LIMIT_GB` in `wrangler.jsonc` stops uploads just below the free 10 GB. If you raise it, Cloudflare charges for the extra storage.

## 2. Android app

Add your address to `android/local.properties` (create the file if it is not there):

```
apiUrl=https://apni-gallery.your-name.workers.dev
```

To make an app you can update later, create a signing key once:

```sh
cd android
keytool -genkeypair -v -keystore release.jks -alias apni -keyalg RSA -keysize 4096 -validity 10000
```

and describe it in `android/keystore.properties` (use the same password for the store and the key):

```
file=release.jks
alias=apni
password=your-password
```

Back up both files somewhere safe. Without them you cannot update an installed app. Then:

```sh
./gradlew assembleRelease
```

The app is `android/app/build/outputs/apk/release/app-release.apk`. Send it to your family and install it.

## 3. First sign-in

```sh
cd server
npm run admin-code
```

The code works once, within 7 days. Enter it with your name in the app's Family tab. You are now the admin and can make a code for everyone else in the app, under Family members.

## 4. Notifications on Android (optional)

Without this everything works except notifications about new photos, comments and likes.

1. Create a project in the [Firebase console](https://console.firebase.google.com) and add an Android app named `com.apnigallery.app`. Download `google-services.json`.
2. Copy `android/firebase.example.xml` to `android/app/src/main/res/values/firebase.xml` and fill in the four values from that file.
3. In Firebase, Project settings, Service accounts, generate a private key. Keep that file out of this folder, and give it to the server:
   ```sh
   cd server
   npx wrangler secret put FCM_KEY < /path/to/service-account.json
   ```
4. Build and install the app again.

## 5. iPhone app (optional)

See "iPhone app" in the [README](../README.md). It needs a Mac.

## Never publish these

`release.jks`, `keystore.properties`, `local.properties`, `wrangler.jsonc`, `server-url.txt`, `firebase.xml`, `Server.swift` and the Firebase service-account key. `.gitignore` already leaves them out.
