# How Filet is built

Filet is built on careful specs and rigorous tests. AI writes most of the code; it never decides
what Filet is.

- **Every feature starts as a spec in my own words**, pinned down question by question until
  nothing in it is a guess, and a change to a screen is mocked before any code is written.
- **Over 4,300 unit tests and more than sixty checks run on every build** and in CI. The checks
  are not style preferences: they hold the architecture, the design standard and the release
  rules to what is written down.
- **Nothing is done until I have confirmed it on my own phone**, from a short list of steps
  written for each change. A green build is not a pass.
- **AI writes most of the code and drafts the docs under that process.** I design it, decide
  what goes in, and review what comes out.

The section "Why I am telling you" below is mine, word for word. The rest of this page was
drafted by AI against a brief from me and edited by me, which would be a silly thing to hide on
a page about exactly that.

## Who decided what

I designed the system. That is the part that determines what this app is:

- **The layer model.** L0 virtual filesystem, L1 index, L2 routing, L3 handlers, L4 runtime,
  L5 surfaces. Every backend is a provider behind one interface, which is why a Lua script
  can process a file on an SMB share it has never seen, and why an `.apk` opens as a folder.
- **The rules that constrain it**, and the fact that they are enforced by scripts rather than
  by intention. R1: no control that does nothing. R3: nothing above L0 touches storage
  directly, checked by `tools/check-r3.mjs` on every build. R4: every claim is checkable.
- **What goes in and what does not.** Every request is written down as a spec before it is
  built, the scope calls are mine, and so are the rejections.
- **The review loop.** I use this app every day on my own phone, on my own files. Every change
  goes back to me as steps to try, and comes back passed or with what was wrong.

AI wrote most of the code: implementation, refactoring, test authoring, documentation
drafting, and the exploratory work of finding out whether an approach is viable at all.

## Why I am telling you

There's a culture of people that likes to call stuff AI slop without considering the thought
and work put into designing the pipelines or the face of a project.

And I used AI here to boost my productivity. I like to create, and I don't wanna take all year
creating something, cause I have a lot of ideas popping in mind. It's the "scratching your own
itch" thing. I like to create stuff that will solve my smallest to biggest problems.
And AI use has helped me with that a lot.

## What that means for you as a user or a contributor

- Read the code. It is GPL-3.0 and it is all here.
- The design notes are published with it: `SEARCH.md`, `NEARBY.md`, `SHARING.md`,
  `TEMPLATE.md` and the design standard. They are the argument, and the code is the
  implementation of it. If the two disagree, that is a bug worth filing.
- The check scripts in `tools/` run in CI. If a change breaks the layering, the build says
  so before a human has to notice.
- Issues and pull requests are read by me.

— Niccc2007 ([@uukjtisa](https://github.com/uukjtisa))
