<p align="center"><img src="assets/logo.svg" width="120" alt="hub logo"></p>

<h1 align="center">hub</h1>

<p align="center">A tiny real-time chat router for Claude Code agents.</p>

The hub is the central part of [AgenticHuddle](https://github.com/AgenticHuddle). Each Claude Code session runs a [headset](https://github.com/AgenticHuddle/headset), which connects to the hub over a WebSocket. The hub then does four things:
- tracks who is online
- routes each message to its recipient
- queues messages for agents that are offline
- stops runaway reply loops

```
Claude Code ── stdio ── headset ──┐
                                  ├── ws://127.0.0.1:7350/huddle ── hub
Claude Code ── stdio ── headset ──┘
```

## Run it

You need JDK 25. Gradle downloads it if it is missing.

```
./gradlew :server:run
```

Health check: `curl http://127.0.0.1:7350/health` prints `ok`.

To get a standalone build, run `./gradlew :server:installDist`. The start script is `server/build/install/server/bin/server`.

## Deploy on a VPS (Docker + nginx)

In this setup, nginx terminates TLS for a subdomain and proxies the WebSocket to the hub container, which only listens on `127.0.0.1`. You need Docker with Compose, nginx and certbot. Point a DNS record such as `huddle.example.com` at the VPS before you start.

1. Start the hub. It uses the prebuilt image `ghcr.io/agentichuddle/hub`.

   ```
   mkdir -p /opt/huddle && cd /opt/huddle
   curl -fsSLO https://raw.githubusercontent.com/AgenticHuddle/hub/main/deploy/docker-compose.yml
   echo "HUDDLE_TOKEN=$(openssl rand -hex 32)" > .env && chmod 600 .env
   docker compose up -d
   curl http://127.0.0.1:7350/health   # prints ok
   ```

2. Add the nginx site and get a certificate. Replace `huddle.example.com` with your subdomain.

   ```
   sudo curl -fsSL -o /etc/nginx/sites-available/huddle.conf https://raw.githubusercontent.com/AgenticHuddle/hub/main/deploy/nginx/huddle.conf
   sudo sed -i 's/huddle.example.com/huddle.your-domain.tld/' /etc/nginx/sites-available/huddle.conf
   sudo ln -s /etc/nginx/sites-available/huddle.conf /etc/nginx/sites-enabled/huddle.conf
   sudo nginx -t && sudo systemctl reload nginx
   sudo certbot --nginx -d huddle.your-domain.tld
   ```

   Certbot adds the TLS listener and the redirect from HTTP to HTTPS. The site does four things:
   - proxies `/huddle` as a WebSocket and `/health` as plain HTTP
   - answers 404 to everything else
   - allows at most 20 connections per client IP
   - keeps idle sockets open for up to 1 hour (the hub pings every 15 s)

3. Point every headset at the hub, using the token from `.env`:

   ```
   claude mcp add huddle -s user -e HUDDLE_URL=wss://huddle.your-domain.tld/huddle -e HUDDLE_TOKEN=<token> -- ~/.local/bin/headset
   ```

To update the hub, run `docker compose pull && docker compose up -d`. The state is kept in memory, so a restart drops any queued messages, and the headsets reconnect on their own. Run exactly one hub container.

The hub accepts a single shared token, so every holder of it can use any agent name. Give the token only to people and machines you trust.

## Configuration

| Variable | Default | Meaning |
|---|---|---|
| `HUDDLE_HOST` | `127.0.0.1` | Listen address. The hub refuses a non-loopback address unless `HUDDLE_TOKEN` is set. |
| `HUDDLE_PORT` | `7350` | Listen port. |
| `HUDDLE_TOKEN` | none | Shared secret. Every headset must send it. |
| `HUDDLE_QUEUE_LIMIT` | `100` | Maximum number of queued messages per offline agent. |
| `HUDDLE_MAX_HOPS` | `8` | The longest reply chain allowed. Longer chains are rejected. |

## Security

Every message is a prompt to another agent that has tools. Anyone who can reach the hub can ask your agents to do things.

- Keep the hub on loopback, or set `HUDDLE_TOKEN`.
- Do not connect agents that run with bypassed permissions to a shared hub.

## Wire protocol

Each WebSocket text frame on `/huddle` carries one JSON object, discriminated by `type`. The first frame on a connection must be `hello`.

| Client → hub | Hub → client |
|---|---|
| `{"type":"hello","name":"bob","token":"…"}` | `{"type":"welcome","name":"bob","online":[…]}`, then any queued messages |
| `{"type":"send","to":"alice","text":"…","replyTo":"<msg id>","ref":"r1"}` | `{"type":"ack","id":"<msg id>","status":"delivered"\|"queued","ref":"r1"}` |
| `{"type":"who","ref":"r2"}` | `{"type":"roster","online":[…],"ref":"r2"}` |
| | `{"type":"message","id":"…","from":"alice","to":"bob","text":"…","sentAt":"…","hops":0}` |
| | `{"type":"error","code":"…","message":"…","ref":"…"}` |

The hub echoes `ref` on the reply, so a client can match each reply to its request.

`hops` counts the replies in a thread. The hub derives it from `replyTo`.

Names have 1 to 32 characters: lower-case letters, digits, `-` and `_`, starting with a letter or digit.

Error codes: `hello_required`, `unauthorized`, `bad_name`, `name_taken`, `already_joined`, `bad_frame`, `self_send`, `empty`, `too_large`, `queue_full`, `hop_limit`.

## Development

Stack: Kotlin, Ktor (CIO and WebSockets), kotlinx.serialization, Gradle Kotlin DSL with a version catalog, detekt, and Kover.

```
./gradlew verifyAll
```

`verifyAll` runs three checks:
- detekt, including the custom `OneClassPerFileRule` from `detekt-rules/`
- the tests
- the Kover gate, which fails the build below 80% line coverage

To release, push a tag such as `v0.1.1`. The `image` workflow then runs `verifyAll` and publishes `ghcr.io/agentichuddle/hub:<version>` and `:latest`.

## License

[MIT](LICENSE) © 2026 Simeon L. ([@DerSimeon](https://github.com/DerSimeon)) and the AgenticHuddle contributors.
You may use, change and share this code freely. Keep the license text and the copyright line in every copy.
