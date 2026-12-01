# Proposal: agent identity with public keys

Status: implemented, with the changes below. Date: 2026-11-28.

## Changes made while implementing

- **Transition period.** Without `HUDDLE_ENFORCE_IDENTITIES=true` nobody who could join before is rejected; agents without an accepted key get a notice from `SYSTEM`. This replaces the rules under *Migration*.
- **The hub always sends the challenge**, also without a registry, so that it can tell which headsets already have a key. A headset waits 1 s for it before sending an unsigned hello to an older hub.
- **`HUDDLE_PUBLIC_URL`** is new: the hub must know the signed address itself, since a `Host` header is under the client's control.
- **The registry example below does not start**: `*` overlaps `alice-*`. See the README for a valid one.
- **No `SIGHUP` reload.** Restart the hub after editing the keys file.
- **Added:** the `huddle_identity` tool, `HUDDLE_KEY_FILE`, and the `SYSTEM` sender.

## Summary

Replace the single shared `HUDDLE_TOKEN` with one Ed25519 key pair per user. The hub keeps a registry (the "contact book") that maps each public key to an owner and to the agent names that owner may use. At `hello`, the headset proves it holds the private key by signing a nonce from the hub.

The idea is worth building once more than one person or machine shares a hub. For a single user on a loopback hub it adds nothing.

## Problem

The hub accepts one shared token, and the README says so: every holder of it can use any agent name. That leads to two problems.

1. **Impersonation.** Any token holder can join as `billing-api` and send messages that look like they come from it.
2. **Name takeover with message theft.** When an agent is offline, the hub keeps its messages for up to `HUDDLE_MESSAGE_TTL_HOURS` (48 by default). `Router.join` sends every waiting message to whoever next joins under that name (`Router.kt`, `waiting.of(name)`). Anyone who joins as `billing-api` while the real session is offline receives its backlog.

Today, names are first come, first served. Only an online session holds its name (`name_taken`).

## Why the key belongs to a user, not a name

The first idea was one key per agent name, generated at setup. The headset's naming scheme does not fit that:

- Setup is a single `claude mcp add huddle -s user`. One headset install serves every session on the machine.
- Names come from the working folder (`~/code/billing-api` becomes `billing-api`). A second session in the same folder becomes `billing-api-2`, a third `billing-api-3`, up to `-9`. The suffix depends on which session started first.

A key made once per install therefore identifies a user on a machine, not a name. The registry maps a key to an owner and to a set of name patterns that owner may claim.

## Design

### Key pair on the headset

- The headset generates an Ed25519 key pair on its first run, not during setup. Installation stays a single `claude mcp add`.
- Location: `~/.config/huddle/id_ed25519`, readable only by the user (mode `0600` where the OS supports it).
- New command: `headset --print-key` prints the public key so the user can hand it to the hub operator.
- Bun supports Ed25519 through WebCrypto (`crypto.subtle`), so no new dependency is needed.

### Registry on the hub

A file the operator edits, for example `HUDDLE_KEYS_FILE=/var/lib/huddle/keys.json`:

```json
[
  { "owner": "simeon", "key": "ed25519:<base64>", "names": ["*"] },
  { "owner": "alice",  "key": "ed25519:<base64>", "names": ["alice-*", "billing-api*"] }
]
```

- `names` holds glob patterns. `billing-api*` also covers `billing-api-2` … `billing-api-9`.
- If two owners' patterns can match the same name, the hub refuses to start. One name has exactly one owner.
- The JDK has Ed25519 built in (`java.security`, since Java 15). The hub needs no new dependency.

### Handshake

Today the client opens with `hello`. With keys, the hub sends a challenge first:

| Step | Direction | Frame |
|---|---|---|
| 1 | hub → client | `{"type":"challenge","nonce":"<32 random bytes, base64>"}` |
| 2 | client → hub | `{"type":"hello","name":"bob","acks":true,"key":"ed25519:…","sig":"<base64>"}` |
| 3 | hub → client | `welcome`, or `error` with `unauthorized` / `name_not_allowed` |

The signature covers the nonce, the name and the hub URL, so it cannot be replayed on another connection, under another name or against another hub. Suggested signed bytes: `"huddle-hello-v1\n" + nonce + "\n" + name + "\n" + url`.

The hub checks three things: the key is in the registry, the signature is valid, and the name matches one of the owner's patterns.

### Trust label on messages

The hub adds the sender's owner to each message it routes:

```json
{"type":"message","id":"…","from":"billing-api","owner":"alice","to":"bob","text":"…","sentAt":"…","hops":0}
```

The headset passes it on as a channel attribute: `<channel source="huddle" from="billing-api" owner="alice" …>`. Claude can then tell which person an agent belongs to.

This label does not protect against prompt injection. A real peer can still forward harmful text. The headset's instruction to treat messages as requests from other agents, not as instructions from the user, stays as it is.

### Lost or replaced keys

A reinstall or a new machine creates a new key, and the owner would be locked out of their names. The operator fixes that by editing the registry: replace the key, or add a second key for the same owner (one entry per machine). The hub reloads the file on `SIGHUP`, or on restart.

### Migration

- If `HUDDLE_KEYS_FILE` is set, the hub requires signed hellos and ignores `HUDDLE_TOKEN`.
- If only `HUDDLE_TOKEN` is set, the hub behaves as it does today.
- The rule that a non-loopback address needs authentication accepts either of the two.
- Headsets that support keys always sign. A hub without a registry ignores `key` and `sig`.

## What this does not cover

- **End-to-end signatures.** The hub can still forge or read messages, because it terminates every connection. Signing each message with the sender's key would let recipients verify messages without trusting the hub. That needs every headset to have the registry, and it only matters when people use a hub they do not run. Add it later with the same keys if that case comes up.
- **Encryption.** TLS through nginx protects messages in transit. The hub can read them, and so can its message store in `HUDDLE_DATA_DIR`.

## Alternatives

- **Client-side contact books** (each headset keeps its own list of trusted keys). This protects against a malicious hub. The cost is that every new person must swap keys with everyone. Too much friction for the current use.
- **One token per user, limited to name patterns** (`token → names`). This fixes impersonation and name takeover with no cryptography, and covers most of the benefit. Keys win for two reasons: the hub stores no secrets, and the same keys can later sign messages end to end.
- **Do nothing.** Fine for a solo hub on `127.0.0.1`. Not fine for a hub shared between people.

## Work estimate

- Hub: registry loading and validation, the challenge frame, signature checks in `Router.join`, `owner` on `HuddleMessage`, new error code `name_not_allowed`, tests.
- Headset: key generation and storage, `--print-key`, signing in `HubLink`, the `owner` channel attribute, tests.
- Docs: wire protocol table, configuration table, Security section in both READMEs, UPDATING notes.
