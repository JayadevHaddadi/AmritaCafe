# Amrita Cafe — Build 80121

### 📋 Menu warnings
- If the menu can't be updated, a small line under the tablet name says so, e.g. "⚠ Menu last updated 3 days ago". Tap it to see why and try again. Tablets without internet only show it after a day.
- The tablet retries every 10 minutes and the line disappears once the menu updates. Lasting problems are reported to the Crash Logs sheet.
- "Force Update All Menus" now says what went wrong instead of always blaming the internet.

### 🛡️ Crash fix
- A price that isn't a number in the Google Sheet (like "60/-") no longer crashes the app. The tablet keeps the last good menu and shows which item is wrong.
- Menu downloads wait longer on slow connections.
