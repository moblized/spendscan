# SpendScan

Scan your receipts and see where your money goes. An Android app built with Kotlin and Jetpack Compose.

## What it does

- **Scan a receipt.** Google's document scanner finds the edges and flattens the photo, and long receipts can span several pages. Text is read on the phone.
- **Check it, then save it.** The store, date, total, tax, tip, payment and each line item are filled in for you. Anything the app wasn't sure of gets the yellow highlighter, and it tells you if the items don't add up to the total.
- **See your month.** Your spending by category and by store, compared with the same point last month, with a bar for each day. Tap a day, store or category to see those receipts.
- **Set budgets.** One for the whole month, one per category, or both. You get a note when a save takes a category past 80% or over budget.
- **Search your receipts.** Finds stores and the items on them, so "milk" shows how often you bought it and what you paid each time.
- **Track your fuel.** Scan a gas receipt, take a photo of the pump when the station doesn't print one, or add a fill-up by hand. Pump displays use digits made of bars, which ordinary text reading can't make out, so the app has its own reader for them. It checks that gallons times price comes to the sale, and uses that to settle any digit that glare left unclear. Each fill-up notes the fuel (regular, midgrade, premium, diesel or E85), read from the receipt when it says and otherwise the same as last time. See what you spend, gallons, price per gallon, miles per gallon and cost per mile, split by fuel when you buy more than one kind, with a bar for each of the last 12 stretches. The page starts over every month, or every week or 2 weeks from a day you pick, like a payday: change it in Settings under Fuel page. Earlier weeks stay one arrow back. Under the bars, see what each of the last 8 weeks came to, or switch to the last 6 months. Fill-ups are receipts underneath, so they count toward your month and budgets once.
- **Add up any days.** Tap the calendar at the top of the Fuel page, then tap the days you want: they needn't be next to each other, and they can run across months. The total, fill-ups, gallons and average price add up as you go. Each week's total sits beside it; tap it to pick the whole week, or the month's total to pick all of it. Tapping a week or month in the Fuel page's list opens it with its days already picked.
- **Split a receipt.** One Walmart run can be part groceries, part home and part health. Add a part for each other category and its amount; the receipt's own category gets the rest, and budgets and the month count each part where it belongs.
- **Business expenses.** Mark a receipt or fill-up as business. The Month page shows the month's and year's business total, the Receipts page can show only business ones, and Settings exports them as a CSV for taxes, with gallons and odometer for fill-ups.
- **Bills with no receipt.** Add rent, a phone plan or anything else that repeats monthly in Settings. On its day each month it adds itself as a receipt, so your month and budgets count it. If the app wasn't opened for a while, it catches up on the months it missed. Deleting a bill keeps the receipts it already added.
- **Return and warranty reminders.** Give a receipt a return-by date (14, 30 or 90 days, or any day) or a warranty date (1 to 3 years, or any day). You get a notification 3 days before a return date and a month before a warranty ends, and the Month page lists what's coming up.
- **Turn extras on or off.** Splits, business expenses, bills and reminders each have a switch in Settings under Extras. Turning one off hides it; nothing you saved with it is lost.
- **Calculator.** An adding machine that keeps a tape of your sums. Open it from the top of the Month page, or from a receipt's Total to drop the answer in.
- **Use your own language model (optional).** Point the app at your own server in Settings and scans are read by your model, with the phone's reading as a fallback.
- **Keep copies in Paperless-ngx (optional).** Every receipt with a photo goes to your own Paperless-ngx as a PDF, with the store, date, total and category filled in. It happens in the background whenever the phone is online, and receipts you delete in the app stay in Paperless.
- **Everything else.** Add a receipt by hand, share a screenshot of a receipt to the app, catch duplicates, export to CSV, and long-press the icon for a scan shortcut.
- **Dark mode**, with a dark version of the launcher icon to match.

## Privacy

Receipts and photos are kept in the app's private storage. The app only goes online to check this repo's Releases for updates and, if you set them up, to send new scans to your own language model server and receipts to your own Paperless-ngx. The scanner and text reader run through Google Play services, on the device.

If your phone backs up to Google, Android includes the receipt list in that backup. Photos are left out, because they'd overrun the 25 MB limit and cancel the whole backup. They do move to a new phone in a direct transfer. Your servers' addresses, keys and tokens are never backed up.

## Reading scans with your own language model

Any server with an OpenAI-style API works, including Ollama, LM Studio, Open WebUI, llama.cpp and vLLM. For Open WebUI, enter its address and the app adds `/api` itself. Use an API key from Open WebUI's **Settings > Account > API keys**, which an admin has to turn on under **Admin Settings > Authentication** first. Use a model that can read images, such as `qwen3.5:9b`, `gemma4:12b` or `qwen3-vl:8b-instruct`. **Find models** groups what your server has into models that read photos, text-only ones, which still work from the text the phone read, and OCR models like `glm-ocr`, which only copy text and can't fill in a receipt. If the model you typed isn't on the server, Settings says so.

Models that think before answering, like Qwen 3.5 and Gemma 4, are asked not to, which Ollama and llama.cpp follow. Open WebUI doesn't pass that on, so they still think there, which works but is slower. To speed them up, turn thinking off for that model in Open WebUI: **Admin Panel > Settings > Models**, edit the model, and set **think (Ollama)** to off under **Advanced Params**.

1. Make the server accept connections from other devices. For Ollama, set `OLLAMA_HOST=0.0.0.0`. For LM Studio, turn on "Serve on Local Network". Allow its port through the computer's firewall.
2. In SpendScan, open **Settings**, enter the address (for example `http://192.168.1.20:11434`), and tap **Find models**.
3. Pick a model. New scans now go to your server, and the review screen says who read each one.

If the server doesn't answer, or doesn't have the model, the app says so and uses the phone's reading. Scans can't reach the server from outside your home network unless you give it an address that works from there. Use `https://` for that, and an API key or similar, because these servers usually have no login of their own.

## Keeping your receipts in Paperless-ngx

[Paperless-ngx](https://docs.paperless-ngx.com/) is a document archive you run yourself. On TrueNAS SCALE it's in the Apps catalog.

1. In Paperless, open the menu under your name, choose **My Profile**, and copy the **API Auth Token** (generate one if it's empty).
2. In SpendScan, open **Settings**, enter Paperless's address under **Paperless-ngx** and paste the token, then tap **Connect and send receipts**.

Each receipt with a photo becomes one PDF document, a page per photo, with:

- **Title:** the store and total, like "Costco $84.12"
- **Created:** the receipt's date
- **Correspondent:** the store
- **Document type:** Receipt
- **Tag:** the receipt's category
- **Total:** a money custom field

Paperless reads the text of each PDF itself, so receipts are searchable there too. If you also run Paperless-AI or paperless-gpt, they'll process these receipts like any new document. Since the app already fills in the title, store, type and category, turn off title, correspondent and document type changes there, or have them skip the Receipt document type, so they don't rename receipts or add a second correspondent for the same store. Editing a receipt in the app puts its own details back either way. Receipts already in the app go first, and new ones go as you save them, in the background, whenever the phone is online. Editing a receipt updates its document; tags and fields you add in Paperless are left alone. Deleting a receipt in the app leaves its document in Paperless. Receipts typed in by hand have no photo, so they stay on the phone.

The phone has to be able to reach Paperless. From outside your home network that means an `https://` address through a reverse proxy or a tunnel. If a login page (Authelia, Authentik and the like) sits in front of Paperless, let `/api` through, since the app signs in with the token instead. If big receipts are turned down as too big, raise the proxy's upload size limit.

## Install

Every push to `main` builds a signed APK. Download it from the [Releases](../../releases) page on your phone and install it (allow "Install unknown apps" for your browser the first time). After that the app offers updates itself. Updates install over the previous version because every build uses the same signing key in `keystore/`.

## How the build works

`.github/workflows/build.yml` runs the unit tests, renders every screen to PNGs with Roborazzi (published to the `screenshots` prerelease), builds and signs the APK, and attaches it to a GitHub release.

To build locally you need JDK 17 and the Android SDK:

```sh
./gradlew testDebugUnitTest assembleRelease
```

## Licenses

The app bundles [Sometype Mono](https://github.com/googlefonts/sometype-mono) and [Doto](https://github.com/oliverlalan/Doto), both under the SIL Open Font License. Copies are in `licenses/`.
