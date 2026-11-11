# Certificate Expiry Watcher Resources

## Knowledge

- [Repo: docs/AGENT-CONTEXT.md](../docs/AGENT-CONTEXT.md)
  Detailed, code-verified description of every component. Use for: anything about how this app behaves.
- [Repo: design spec](../docs/superpowers/specs/2026-11-10-certificate-watcher-design.md)
  Why the app was designed this way. Use for: "why" questions.
- [Repo: CheckService.java](../backend/src/main/java/dev/certwatcher/check/CheckService.java) and [TlsCertificateFetcher.java](../backend/src/main/java/dev/certwatcher/check/TlsCertificateFetcher.java)
  The actual code that checks a domain and reads its certificate. Use for: the core of the app.

## Wisdom (Communities)

- None added yet. User has not been asked about communities.

## Gaps
- No external, high-trust explainer for "what a TLS certificate and handshake are" has been vetted yet (needs a primary source such as MDN or an RFC, checked before citing).
