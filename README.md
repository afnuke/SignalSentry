# SignalSentry

<iframe width="315" height="560" src="https://www.youtube.com/embed/Fdz5E3GIfgw" title="SignalSentry — How It Works" frameborder="0" allowfullscreen></iframe>

[Watch on YouTube](https://youtube.com/shorts/Fdz5E3GIfgw)

**Status: ALPHA — v0.3.4**

**Tower map:** [afnuke.github.io/SignalSentry](https://afnuke.github.io/SignalSentry/) — the notebook's 219 towers as a registry and data page. Pins arrive with V0.5, which attaches the phone's own position to each shared sighting.

> **SignalSentry needs root right now — we need tower data, and root is how it gets it. That lasts until the map system is built; once the map is up, the tower data can be shared.**

## What it is

SignalSentry watches serving-cell telemetry on a rooted Android phone. It learns the towers you actually live among — building a notebook of known towers over repeated sessions — and then flags the signs of an IMSI catcher (a fake cell tower):

- **Isolated towers** — a strong tower that shows up alone, without the usual neighbors around it.
- **Forced 2G downgrades** — the phone pushed down from LTE to old 2G, a classic catcher move.
- **Cell-identity anomalies** — tower identities that change, vanish, or don't match the notebook.

Verdicts come in plain words: **SECURE** for known ground, **WATCH** (amber) when something is off, and **THREAT** for a possible isolated tower or a detected downgrade. It can't prove what a tower is — it can prove it's not your normal.

## Why root

Android won't hand the full tower picture — the serving cell and its neighbors, with identities — to a normal app. We need tower data, and root is how SignalSentry gets it right now. The map system, once built, is the path off root: tower data gets shared through the map instead of being read off one phone.

## Status

Alpha. v0.3.4 (versionCode 9) runs today on Bryan's Pixel 7a — rooted, out on real routes, notebook long trained. Android 8.0+ (API 26), target API 35. Expect rough edges; that's what alpha means.

## Building

Kotlin, single-module Android app. Built with Gradle 9.6.0 on JDK 25. Two things are deliberately **not** in this repo:

- The signing keystore. The shipped APK is signed with SignalSentry's pinned key, kept off GitHub, so updates install in place over earlier builds.
- The Gradle wrapper jar and scripts. The wrapper properties are in the tree; build with a local Gradle 9.6.0.

The v0.3.4 APK is the asset on the **v0.3.4-alpha** release.

---

Built by Bryan Lee (Afnuke), in AI collaboration.
