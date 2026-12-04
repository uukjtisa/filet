# site

The public files Filet's links depend on, and the relay the Portal page reads through. None of
them holds anything secret.

| File | Served at | What it does |
|---|---|---|
| `l/index.html` | `https://uukjtisa.github.io/filet/l` | The page a Filet link lands on when a phone did not hand it to Filet: Open in Filet, or Get Filet. It reads the link's `#` part in the browser. A drive link shows only the drive's name. A Filet Portal link is opened in the browser: the sealed list of files is fetched from its host and opened with the key in the `#`, the names, sizes and dates are shown, and each file can be downloaded and opened right there - so a browser, or a Filet too old to read the link, still gets the files. |
| `pc/index.html` | `https://uukjtisa.github.io/filet/pc` | The address the README gives for Filet Desktop Network Tool. GitHub's `releases/latest` belongs to the app, so this asks GitHub's API for the newest release tagged `filet-desktop-network-tool-v*` and goes to it, or offers the list of the tool's releases when the API can't be reached. |
| `relay/` | A Cloudflare Worker at `https://filet-portal-relay.niccc2007.workers.dev` | Fetches a sealed Portal piece from a Portal host for the page, for the hosts that refuse a page's read. See below. |
| `.well-known/assetlinks.json` | `https://uukjtisa.github.io/.well-known/assetlinks.json` | Android's check before it opens `https://uukjtisa.github.io/filet/l` links straight in Filet instead of the browser. It names the app and the certificates allowed to. |

`l/index.html` and `pc/index.html` are published from the `gh-pages` branch, which holds only
them and `.nojekyll`; the copies here are the source, and a change to one is copied there as its
own commit.

A browser reaches every Portal host, but it hands the page a file's bytes only when the host
allows cross-site reads. Of the hosts only Litterbox does (checked 2026-11-19 with a real file on
each; Uguu and x0.at do not, and 0x0.st has stopped taking uploads). Litterbox is the first host a
send tries for the list of files and for every part, so a send that is not scattered opens in a
browser directly. Scatter deals pieces over every host on purpose, and the page reads a piece on any
other host through the relay.

The relay (`relay/worker.js`) takes `GET /?u=<address of a piece>`, fetches it, and answers with the
header that lets the page read it. It refuses anything that is not a GET, any address not on a
Portal host, a redirect off them, and any file that does not begin as a sealed Portal piece does
(`FPT1`, asked for as the file's first bytes before the piece streams through), so it cannot be
used to fetch the rest of the internet, nor anything else people keep on those hosts. It
sees the piece's address and sealed bytes and nothing it could open: the key is in the link's `#`
part, which a browser never sends, and a changed byte fails the page's check on that piece. It is
deployed with `npx wrangler deploy` from `relay/`, and its address is in `RELAY` and in
`connect-src` in `l/index.html`. With `RELAY` empty, a piece on another host fails on the page
with that reason, pointing to Open in Filet on Android.

The page's Content-Security-Policy lets it reach the Portal hosts and the relay and nothing else.
`tools/check-portal-hosts.mjs` fails when the app's hosts, the page's lists, its
Content-Security-Policy and the relay's list disagree.

The second one has to be at the root of the `uukjtisa.github.io` host, which GitHub Pages serves
from a repository of that exact name, not from this one. The copy here is the source; the
repository `uukjtisa.github.io` holds only that file.

The fingerprints are the release key's (`dev.niccc2007.filet`) and the debug key's
(`dev.niccc2007.filet.debug`). A new signing key means a new line here before its first release,
or links stop opening in Filet on phones that install that build.
