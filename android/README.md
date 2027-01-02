# Stash for Android

A small Android app for Stash, the read-it-later app.

It shows your saved links, lets you read them, and saves a link that you share from another app.

## Build

You need the Android SDK (platform 36) and Java 21.

```
cd android
echo "sdk.dir=$HOME/Android/Sdk" > local.properties
./gradlew testDebugUnitTest assembleDebug
```

The app is then in `app/build/outputs/apk/debug/app-debug.apk`.

Copy that file to the phone and open it to install.

Android asks once to allow installing from that source.

## Log in

The app asks for the address of your Stash, your name and your password.

With a Stash that has one user, the name can stay empty.

The default address is in `app/build.gradle.kts` (`DEFAULT_SERVER`).

The server gives a session that lasts a year.

The app also keeps the password, locked with a key from the key store of the phone.

It uses the password to log in again by itself when the server no longer knows the session.

*Log out* removes the session and the password.

## Settings

*Settings* is in the menu with the three dots.

- **Your Stash**: the address (URL), the login name and the password, or the API key.

  With an API key the app does not need the password.

  You find the API key in Stash on the web under *Tools*, *Account*.

  *Save and test* tries them on the server, and keeps them only when the server accepts them.

  Another address or name empties the links on the phone, because they belong to the old one.

- **Offline mode**: with *Work offline* on, the app does not contact your Stash.

  You read the links that are on the phone, and your changes wait until you turn it off.

  The menu has the same switch: *Work offline* and *Go online*.

- **Links on the phone**: how many links the phone keeps, when the last sync was, and *Sync now*.

When the server has no password, leave the password empty.

## Screens

- **List**: the links of *To read*, with the title, the site, the reading time, the date and the tags.

  The menu on the left switches to *Favourites*, *Archive*, *Everything* and *Dead links*, and lists the tags, the largest first.

  A tap on a tag shows the links with that tag.

  The magnifying glass searches in the title, the address, the tags and the article text.

  Pull the list down to refresh it; the app loads more links when you reach the end.

- **Reader**: the article text that Stash kept, without the rest of the page.

  The star makes the link a favourite, and *Archive* moves it out of *To read*.

  A favourite is a link to remember: it stays in *Favourites* after you read and archive it.

  Every line of a list has the same star, so you can mark a link without opening it.

  The menu opens the original page, shares the link, changes the tags, changes the text size, and deletes the link.

  A tap on a link in the article opens the browser.

- **Add a link**: the round button with the plus sign, at the bottom right of the list, asks for the address of a page and saves it.

  You can type the address or paste it; `https://` may be left out.

- **Share**: choose *Stash* in the share menu of a browser or another app, and the link is saved.

- **Offline**: the phone keeps the newest links of *To read* and your favourites, with their article text.

  Without a connection the lists show those links, and the reader shows their text.

  A change that you make without a connection (archive, favourite, tags, delete, a shared or added link) waits on the phone and goes to the server at the next sync.

  The sync runs when you open the app or pull the list down; it does not run while the app is closed.

  *Settings* sets how many links the phone keeps: none, 50, 200 (the default), 500, 2000, or all articles.

  *All articles* downloads every link of *To read*, the favourites and the archive, with its article text.

  The first time takes long with many links; the download goes on where it stopped at the next sync.

  Pictures are not kept: without a connection only the pictures that you saw before may show.

The app follows the light or dark setting of the phone.

## How it talks to the server

The app uses the JSON API under `/api` (see the README of the server) with the session cookie.

The reader shows the article in a web view with JavaScript turned off.
