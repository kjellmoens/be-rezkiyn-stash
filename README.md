# Stash

Stash is a read-it-later app that you host yourself, and a home for your Pocket list now that Pocket has closed.

You save a link, and Stash keeps a clean copy of the article text so you can read it later.

It has a web page, a browser addon for Chrome, Edge and Firefox, and an Android app.

## Coming from Pocket

Stash is made to take over from Pocket.

- **Your Pocket list comes along.**

  Stash imports the CSV export file of Pocket: the links, their titles, the dates, the tags, and whether a link was read.

- **It looks familiar.**

  You find the same lists: *To read*, *Archive* and *Favourites*, with tags and a search.

- **Tools made for Pocket keep working.**

  Stash answers the calls of the Pocket API (`/v3/add`, `/v3/get`, `/v3/send` and the login flow).

  A tool works with Stash when you can change its address from `https://getpocket.com` to the address of your Stash.

- **It does more than Pocket did.**

  Stash keeps the article text for good, lists dead links apart, gives tags by itself, and runs on your own server.

The details are under [The second API, for tools made for Pocket](#the-second-api-for-tools-made-for-pocket), with the few points where Stash answers differently.

## Why Stash

- **Your links stay yours.**

  Everything is on your own server, in one database file that you can copy and back up.

  No company can close the service.

- **The article stays readable when the page is gone.**

  Stash keeps the text at the moment you save the link, and moves dead links to a list of their own.

- **You read without noise.**

  The reader shows only the article: no adverts, no pop-ups, no tracking.

- **You read anywhere, also without a connection.**

  The Android app keeps your newest links and your favourites on the phone, and sends your changes later.

- **Saving takes one click.**

  Use the browser addon, a bookmark button, or the share menu of your phone.

- **The tags make themselves.**

  You write your own list of tags, and a language model picks one for every link.

  The model can run on your own server, so nothing leaves your home, or at a service such as Anthropic or OpenAI with your own key.

- **It is small and easy to run.**

  One container, one file, no other services needed.

- **It fits the whole family.**

  Every user has a list, tags and a password of their own.

- **You can move in and out.**

  Stash imports a Pocket export or a bookmark file, and exports everything as JSON.

Every user has a list of their own, with their own tags, password and API token.

It works just as well for one person: with one user it asks for the password alone.

## What it does

- **Save**: paste a link in the box at the top, or use the browser button (see *Tools* in the app).

  Stash removes tracking parameters such as `utm_source` from the address.

- **Read**: Stash downloads the page in the background and keeps the title, a picture and the main text.

  The reader view shows only that text.

  You can change the text size and choose light, sepia or dark colours.

- **Organise**: every link is in *To read* or in the *Archive*.

  You can mark a link as a favourite and give it tags.

- **Tags by themselves**: Stash can give every link one tag from your own list.

  You write the list under *Tools*: one tag per line, and after a colon what belongs to the tag (`cooking: recipes and food`).

  A language model picks the tag when the download of a link is over.

  The model is the one of the server (see *Settings*), or one of your own: under *Tools* you fill in the address of the API, the name of the model and your own API key.

  This works with OpenAI, Anthropic, OpenRouter, Mistral, Google Gemini and any other service with the OpenAI API.

  With a model of your own, Stash sends the text of your links to that service, and the service bills you.

  A link is asked about once, so a tag that you remove does not come back.

  A link that already has a tag of the list keeps it, and a dead link gets none.

  The links from before you made the list get their tag in the background, the newest first.

- **Users**: the first user is the administrator, and adds the other users under *Tools*.

  With `ALLOW_SIGNUP=true` anyone who can reach the page can make an account.

  Under *Tools* every user changes the password, and finds the API token for the addon, the app and scripts.

- **Dead links**: a link whose page is gone goes to *Dead links* and leaves the other lists.

  A link is dead when the site answers "not found" (status 404 or 410) or when the site cannot be reached at all.

  A link whose site blocks programs, or has a temporary error, is not dead and stays in its list.

  *Try again* downloads the page again; when it answers, the link goes back to its list.

- **Search**: the search box looks in the title, the address, the tags and the article text.

  Every word you type must match, and a word also matches the start of a longer word.

- **Import**: *Tools* reads an export file from another read-it-later service.

  It reads a CSV file with the columns `title`, `url`, `time_added`, `tags`, `status`, and an HTML bookmark file.

  A link that is already saved is skipped.

- **Export**: *Tools* downloads all links as one JSON file, without the article text.

## Settings

The settings are environment variables.

| Variable | Default | Meaning |
|---|---|---|
| `WEB_PORT` | `8080` | The port the app listens on. |
| `DB_PATH` | `data/stash.db` | The SQLite database file.<br>Everything is in this one file. |
| `APP_USER` | `admin` | The name of the first user.<br>Stash makes this user at the first start; later the setting is not used. |
| `APP_PASSWORD` | empty | The password of the first user.<br>When it is empty, the first user has no password: there is no login, and anyone who can reach the address can use the app, until you set a password under *Tools*. |
| `API_TOKEN` | random | The API token of the first user.<br>Send a token as `Authorization: Bearer <token>`. |
| `ALLOW_SIGNUP` | `false` | `true`: anyone who can reach the page can make an account. |
| `ALLOW_PRIVATE_ADDRESSES` | `false` | `true`: Stash also downloads pages inside the private network of the server, and a user may point to a model there.<br>Keep it `false` when you do not know all users. |
| `LLM_BASE_URL` | empty | The model of the server, for the tags: the address of an API in the shape of the OpenAI API, such as `https://api.openai.com/v1` or `http://ollama:11434/v1`.<br>When it is empty, only users with a model of their own get tags by themselves. |
| `LLM_API_KEY`, `LLM_MODEL` | empty | The key and the name of the model for `LLM_BASE_URL`. |
| `LLM_PROVIDER` | `openai` | `anthropic`: `LLM_BASE_URL` is the Anthropic API (`https://api.anthropic.com/v1`). |
| `TAGGER_BACKLOG_PER_HOUR` | `100` | How many older links without a tag Stash takes up each hour.<br>A new link does not wait for this. |

The three `APP_` and `API_` settings only make the first user.

A database file from before Stash had users goes to the first user, and Stash keeps a copy of the file as it was next to it (`stash.db.before-users-…`).

A password is kept as a salted hash.

The tables of the database are described in [`schema.sql`](schema.sql).

Stash makes them itself at the first start; the file is for reading.

The API key of a user's own model is kept as it is in the database file, because Stash needs it to ask the model; the page never shows it again.

## Run it

```sh
mvn package
APP_PASSWORD=choose-one java -jar target/stash.jar
```

Then open `http://localhost:8080`.

## The API

All calls are under `/api` and use JSON.

| Call | What it does |
|---|---|
| `POST /api/login` with `{"user": "...", "password": "..."}` | Logs in and sets the session cookie.<br>With one user, `user` can be left out. |
| `POST /api/signup` with `{"user": "...", "password": "..."}` | Makes an account, when `ALLOW_SIGNUP` is on. |
| `GET /api/account` | Gives your name, your API token, your tag list and your model (never the key of the model). |
| `GET /api/models` | The services and models that *Tools* offers for a model of your own.<br>The list is in the database; `src/main/resources/models.json` fills it the first time. |
| `PUT /api/models` with `services`, `DELETE /api/models` | Administrators only: changes the list, or puts the first list back.<br>A service has `name`, `provider` (`openai` or `anthropic`), `url` and `models`. |
| `PATCH /api/account` with `password` and `oldPassword`, `facets`, or `model` | Changes your password, your tag list (`facets`), or your own model (`model`: `provider`, `url`, `model`, `key`). |
| `POST /api/account/token` | Gives you a new API token; the old one stops working. |
| `POST /api/account/model/test` | Asks your model one sample question and says if it works. |
| `GET /api/users`, `POST /api/users`, `PATCH /api/users/{id}`, `DELETE /api/users/{id}` | For the administrator: lists the users, adds one (`name`, `password`), sets a new `password`, deletes one with all links. |
| `GET /api/items?view=unread\|archive\|favorites\|all\|dead&tag=&q=&limit=&offset=` | Lists links. |
| `POST /api/items` with `{"url": "...", "title": "", "tags": []}` | Saves a link.<br>A link that is already saved moves back to *To read*. |
| `GET /api/items/{id}` | Gives one link with the article text. |
| `PATCH /api/items/{id}` with `status`, `favorite`, `title` or `tags` | Changes a link.<br>`status` is `unread` or `archived`. |
| `DELETE /api/items/{id}` | Deletes a link. |
| `POST /api/items/{id}/refetch` | Downloads the article again. |
| `GET /api/tags`, `GET /api/counts` | Give the tags and the numbers per list. |
| `POST /api/import` with the file as the body | Imports an export file. |
| `GET /api/export` | Gives all links as JSON. |

## The browser addon

The folder `extension/` holds an addon for Chrome, Edge and Firefox.

- The toolbar button saves the page you are on.

  The shortcut is `Alt+Shift+S`.

- The right-click menu saves the page, or the link you clicked on.

- The button shows `✓` when the link is saved and `!` when something went wrong.

  Hover over the button to read the reason.

The addon logs in with your API token, which you find in Stash under *Tools*, *Account*.

To install it:

- **Chrome or Edge**: open `chrome://extensions`, turn on *Developer mode*, click *Load unpacked* and choose the folder `extension/`.

- **Firefox** (version 128 or newer): open `about:debugging#/runtime/this-firefox`, click *Load Temporary Add-on* and choose `extension/manifest.json`.

  Firefox removes a temporary addon when it closes.

  To keep it, the addon must be signed by Mozilla (see below).

Internet Explorer cannot run this addon: it is retired and does not know this kind of addon.

Its successor, Edge, runs the addon as Chrome does.

To package and sign the addon:

- `extension/package.sh` checks the addon and makes `extension/dist/stash-<version>.zip`, one file for Chrome, Edge and Firefox.

- **Firefox**: `extension/sign-firefox.sh` has Mozilla sign it, and gives a `.xpi` file that Firefox keeps.

  It needs the API key of an account at addons.mozilla.org (free).

- **Chrome**: upload the zip at the Chrome Web Store developer dashboard (an account costs 5 dollars, once).

- **Edge**: upload the zip at Microsoft Partner Center (free).

  Chrome and Edge only keep an addon that comes from their store, or one loaded unpacked in developer mode.

The options page opens after the install.

Fill in the address of your Stash and the API token, and click *Save and test*.

The addon asks for access to that one address only.

## The Android app

The folder `android/` holds an app for Android phones (see `android/README.md`).

It shows the lists and the tags, has a reader, and saves a link that you share from another app.

It keeps the newest links of *To read* and your favourites on the phone, so you can read without a connection.

## The second API, for tools made for Pocket

Stash also answers the calls of the "v3" API that Pocket had.

A tool that was written for Pocket then works with Stash, when you can change its base address from `https://getpocket.com` to the address of your Stash.

| Call | What it does |
|---|---|
| `POST /v3/add` | Saves a link (`url`, `title`, `tags`). |
| `POST /v3/get` | Lists links.<br>It knows `state`, `favorite`, `tag`, `search`, `domain`, `since`, `sort`, `count` and `offset`. |
| `POST /v3/send` | Does a list of `actions`: `add`, `archive`, `readd`, `favorite`, `unfavorite`, `delete`, `tags_add`, `tags_remove`, `tags_replace`, `tags_clear`, `tag_rename`, `tag_delete`. |
| `POST /v3/oauth/request`, `GET /auth/authorize`, `POST /v3/oauth/authorize` | The login flow of such a tool.<br>On the page you give the password of Stash. |

- The `access_token` is your API token.

  A tool gets it through the login flow, where you give your name and password, or you fill it in yourself.

- The `consumer_key` can be any text: Stash does not check it.

- The calls take JSON, a form, or the query string, and answer with JSON.

- These things differ from Pocket: `since` looks at the date a link was added, `time_updated` is the date it was added, and dead links only show with `state=all`.

## Good to know

- The pictures in a card and in the reader view come from the original site.

  Stash keeps the address of a picture, not the picture itself.

- Some sites block downloads by programs or need a login.

  For such a link Stash shows *Could not get the article*, and the link to the original page still works.

- The app does not download addresses inside the private network of the server, unless `ALLOW_PRIVATE_ADDRESSES` is `true`.

  Such a link is saved, but it has no article text.

## Build the image

The image tag is the version in `pom.xml` (`YYYY.MM.DD`, then `.2`, `.3` for more builds on one day).

```sh
./build-and-push.sh
```

The script pushes `repository.wildfire.thebaseline.be/stash:<version>`.

The manifests and the install script belong in the `wildfire` repo, in the folder of the app.

## Licence

Stash is free software under the GNU Affero General Public License, version 3 (AGPL 3.0); the full text is in `LICENSE`.

You may use, change and share Stash, also in a business.

When you change Stash and let other people use your version, also over a network, you must give them the source of your version under the same licence.

Copyright (C) 2026-2027 Kjell Moens.
