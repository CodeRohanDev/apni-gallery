# Contributing

Found a bug or have an idea? Open an issue first, so nobody spends time on something that won't be merged. Never attach real family photos, codes, keys or your server's address.

For a security problem, do not open a public issue. Use "Report a vulnerability" in the repository's Security tab.

Before a pull request:

- Server: `cd server && npm run check`, then `npm test` (see the [README](README.md))
- Android: `cd android && ./gradlew assembleDebug testDebugUnitTest`
- iPhone logic: `cd ios && swift test`
- Every text people see needs both English and Hindi: `tr("English", "हिन्दी")`
- Keep it small: one change per pull request, no new library where a few lines do

Pull requests are accepted only under the [contributor agreement](CLA.md). You keep your copyright, and the project may also be offered under other licences, for example as a paid hosted service.
