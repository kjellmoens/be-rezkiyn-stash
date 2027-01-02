---
title: "Stash MVP1 (version 1.0) and versions 1.1 to 1.1.3"
product_version: "1.1.3"
template: prd
label: "Initiative PRD"
version: 1.0.0
status: draft
created: "2027-01-01"
updated: "2027-01-01"
---

# Stash MVP1 (version 1.0)

This document is a draft.

It describes the product as it runs today, with one section per version.

Kjell has not reviewed it yet.

The longer description of the product is `README.md`, and `android/README.md` for the Android app.

## Table of Contents

- [What MVP1 is](#what-mvp1-is)
- [Version 1.1](#version-11)
- [Version 1.1.1](#version-111)
- [Version 1.1.1.1](#version-1111)
- [Version 1.1.1.2](#version-1112)
- [Version 1.1.1.3](#version-1113)
- [Version 1.1.2](#version-112)
- [Version 1.1.2.1](#version-1121)
- [Version 1.1.2.2](#version-1122)
- [Version 1.1.3](#version-113)
- [Problem and users](#problem-and-users)
- [Scope and non-goals](#scope-and-non-goals)
- [Invariants](#invariants)
- [Epic map](#epic-map)
- [Deferred decisions and risks](#deferred-decisions-and-risks)

## What MVP1 is

MVP1 is Stash as it ran before this repository had git and version numbers.

It is called version 1.0 here.

It has no git tag, because git came with version 1.1.

| Item | Value |
|---|---|
| Version | 1.0, also called MVP1 |
| Server image | `stash:2027.01.01` |
| Browser addon | 1.1.0 |
| Android app | 2027.01.01 (build 2) |

### What it holds

**The server saves links and keeps the article text.**

It has the lists *To read*, *Favourites*, *Archive*, *Everything* and *Dead links*, tags, and a search.

It has users with a password and an API token.

It can give every link a tag by itself, with a language model of the server or of the user.

**The browser addon saves the page you are on.**

Its options page holds the address of the Stash and the API token.

**The Android app shows the lists, has a reader, and saves a link that another app shares.**

It keeps the newest links on the phone for reading without a connection.

**A second API answers tools that were made for Pocket.**

## Version 1.1

Version 1.1 builds on version 1.0.

It is a big feature, so the number goes up by 0.1.

The source is the git tag `v1.1`.

The Android app of this version is 2027.01.01.2 (build 3).

The server image did not change and is not deployed again; only the version line under *Tools* is new in the source.

### What changed

**The Android app has a settings screen.**

It holds the address (URL) of the Stash, the login name and the password.

An API key can take the place of the password.

*Save and test* tries them on the server, and keeps them only when the server accepts them.

The phone keeps the password and the API key locked with a key from its key store.

The app logs in again by itself when the server no longer knows the session.

**The Android app has an offline mode.**

With *Work offline* on, the app does not contact the server.

It shows the links that are on the phone, and changes wait until offline mode is turned off.

The settings also hold how many links the phone keeps, the time of the last sync, and *Sync now*.

**Every line of a list in the Android app has a star.**

The star makes the link a favourite without opening it.

A favourite stays in *Favourites* after it is read and archived.

**The web page shows the version of Stash under *Tools*.**

**The repository has git and BMad.**

### Limits

The new parts of the Android app were built and the unit tests pass; nobody has tried them on a phone yet.

Pictures still need a connection.

## Version 1.1.1

Version 1.1.1 builds on version 1.1.

It is a small feature, so the number goes up by 0.0.1.

The source is the git tag `v1.1.1`.

It is not deployed yet; the server image for it will be `stash:2027.01.01.2`.

### What changed

**Tools offers a list of services and models to choose from.**

A user who fills in a language model of their own chooses a service, and then a model of that service.

The address of the service is filled in by itself, and another model name can still be typed.

**The list is kept in the database.**

It is in the new table `settings`, under the name `models`.

The file `src/main/resources/models.json` fills the list the first time.

**An administrator changes the list under Tools.**

The list is shown as JSON; *Back to the first list* puts the list of `models.json` back.

The calls are `GET`, `PUT` and `DELETE /api/models`.

### Limits

The names of the models of OpenAI, Google, Mistral and OpenRouter in the first list were not checked against those services.

## Version 1.1.1.1

Version 1.1.1.1 builds on version 1.1.1.

It is a fix, so the number goes up by 0.0.0.1.

The source is the git tag `v1.1.1.1`.

The Android app of this version is 2027.01.01.3 (build 4); the server did not change.

### What changed

**Saving the settings in the Android app no longer shows the login screen.**

Kjell reported that *Save and test* led back to the login screen.

The likely cause: the app set the session aside during the test, and a sync that ran at the same moment was refused by the server.

The app now stops the sync before the test, and keeps the session until the new one is there.

**A sync that the server refuses logs in again with the saved password.**

### Limits

The fix was not tried on a phone or in an emulator; the emulator on the build machine has no access to hardware acceleration.

## Version 1.1.1.2

Version 1.1.1.2 builds on version 1.1.1.1.

It changes only the description, so the number goes up by the smallest step, 0.0.0.1.

The source is the git tag `v1.1.1.2`.

### What changed

**The README starts with a section "Why Stash".**

The repository is public on GitHub now, so the section tells a visitor what Stash gives them.

The GitHub repository has a short description and topics.

## Version 1.1.1.3

Version 1.1.1.3 builds on version 1.1.1.2.

It changes only the description, so the number goes up by the smallest step, 0.0.0.1.

The source is the git tag `v1.1.1.3`.

### What changed

**The README has a section "Coming from Pocket", before "Why Stash".**

It tells that Stash imports the Pocket export, has the same lists, and answers tools that were made for the Pocket API.

The short description on GitHub names Pocket too.

## Version 1.1.2

Version 1.1.2 builds on version 1.1.1.3.

It is a small feature, so the number goes up by 0.0.1.

The source is the git tag `v1.1.2`.

The Android app of this version is 2027.01.01.4 (build 5); the server did not change.

### What changed

**The Android app can download all articles.**

*Settings*, *Links on the phone* has the new choice *All articles, also the archive*.

The phone then keeps every link of *To read*, the favourites and the archive, with its article text.

Dead links stay out, because they have no article text.

A download that stops goes on where it stopped at the next sync.

### Limits

The app asks the server for one article at a time, so many thousands of links take long the first time.

The sync runs only while the app is open.

This was not tried on a phone.

## Version 1.1.2.1

Version 1.1.2.1 builds on version 1.1.2.

It changes no behaviour, so the number goes up by the smallest step, 0.0.0.1.

The source is the git tag `v1.1.2.1`.

### What changed

**Stash has a licence: the GNU Affero General Public License, version 3.**

Kjell chose it for the public repository.

The text is in `LICENSE`, and the README and `pom.xml` name it.

Anyone may use, change and share Stash, also in a business.

Who offers a changed Stash to other people, also over a network, must give them the source under the same licence.

## Version 1.1.2.2

Version 1.1.2.2 builds on version 1.1.2.1.

It changes no behaviour, so the number goes up by the smallest step, 0.0.0.1.

The source is the git tag `v1.1.2.2`.

### What changed

**The database schema is in a file of its own, `schema.sql`.**

Before, the schema was only in the Java code, in `Database.java`.

The file lists the tables, the search index and the two indexes, and it explains the columns.

The file is for reading: Stash still makes the tables itself at the first start.

A test fails when the file and the code differ, so the file stays true.

The README points to the file.

## Version 1.1.3

Version 1.1.3 builds on version 1.1.2.2.

It adds a small feature, so the number goes up by 0.0.1.

The source is the git tag `v1.1.3`.

The Android app is version `2027.01.02` (`versionCode` 6).

### What changed

**The Android app has a button to add a link.**

Before, the app could only save a link that another app shared with it.

The list now has a round button with a plus sign, at the bottom right.

A tap opens a box that asks for the address of the page.

The user types or pastes the address, and *Save* sends it to Stash.

The address may miss `https://`: the server adds it, as it does for the web page.

Without a connection the link waits on the phone and goes to the server at the next sync, like a shared link.

The search of the app did not change: it is behind the magnifying glass at the top of the list.

## Problem and users

Kjell saves many links to read later, and wants them on his own server.

He reads on the PC and on the phone, also without a connection.

His family can have their own accounts.

## Scope and non-goals

In scope: saving, reading, tagging and finding links, on the web, in the browser and on Android.

Not in scope: an app for iPhone, sharing links with other people, and a public service.

## Invariants

- A link belongs to one user.

- The API token or a session is needed for every call when the Stash has a password.

- A change made on the phone without a connection reaches the server later, or is dropped when the server refuses it.

## Epic map

| Epic | What | State |
|---|---|---|
| 1 | Server: save, read, tag, search | done in 1.0 |
| 2 | Browser addon | done in 1.0 |
| 3 | Android app with offline reading | done in 1.0 |
| 5 | List of language models in the database | done in 1.1.1, not deployed |
| 4 | Android settings, offline mode and favourites in the lists | done in 1.1, not tried on a phone |

## Deferred decisions and risks

- The repository has no remote.

- The Android app is a debug build, installed by hand.

- The browser addon is loaded unpacked; it is not in a store.
