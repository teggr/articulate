# articulate

A service for converting YouTube videos into readable blog articles.

![articulate form image](/docs/Articulate-form.png)

## How it works

1. Paste a YouTube URL
2. The backend fetches the transcript from Supadata's API
3. The transcript is cleaned (filler words, `[Music]` tags, etc. removed)
4. A two-step AI pipeline (Gemini Flash via Spring AI) converts the transcript into a polished Markdown blog article
5. The API returns the title, Markdown, and rendered HTML

![articulate article](/docs/Articulate-article.png)

## Tech stack

| Layer    | Technology                                    |
|----------|-----------------------------------------------|
| Backend  | Java 25, Spring Boot 4, Spring AI 2           |
| AI model | Gemini 2.5 Flash (via OpenAI-compatible API)  |

## Prerequisites

- Java 25+
- Maven 3.9+
- A [Google AI Studio](https://aistudio.google.com/) API key (free tier available)
- A [Supadata](https://supadata.ai/) API key for transcript retrieval
- A separate Auth0 **Regular Web Application** in the shared identity tenant
  (do not reuse Storybook's client credentials)

## Running locally

```bash
GEMINI_API_KEY=your-key-here \
SUPADATA_API_KEY=your-key-here \
AUTH0_ISSUER_URI=https://YOUR_TENANT/ \
AUTH0_CLIENT_ID=YOUR_ARTICULATE_CLIENT_ID \
AUTH0_CLIENT_SECRET=YOUR_ARTICULATE_CLIENT_SECRET \
ARTICULATE_ALLOWED_EMAILS=APPROVED_EMAILS_COMMA_SEPARATED \
ARTICULATE_BASE_URL=http://localhost:8080/ \
SESSION_COOKIE_SECURE=false \
mvn spring-boot:run
```

Run from the repository root. Supply the actual values through your shell or a
local, gitignored secret store; never commit them. `SESSION_COOKIE_SECURE=false`
is **only** for local HTTP development. Cookies default to Secure, HttpOnly,
SameSite=Lax; keep Secure enabled and use HTTPS in deployment.

Then open `http://localhost:8080/` for the public landing page. `/generate`,
`/articles`, and all other non-public routes require login. The landing page,
CSS/JS, favicon and `GET /share/**` remain public.

## OIDC authentication and private access

Articulate uses Spring Security's native OIDC Authorization Code flow, with the
`auth0` registration ID and only `openid profile email` scopes. Tokens and client
credentials stay on the server; the browser uses the application's HTTP session.
Spring validates the OIDC protocol and discovers provider endpoints from the issuer.
There is no local password or remember-me login.

Required runtime settings:

| Environment variable | Purpose |
|----------------------|---------|
| `AUTH0_ISSUER_URI` | Tenant issuer URL, including its trailing slash, e.g. `https://YOUR_TENANT/` |
| `AUTH0_CLIENT_ID` | Articulate's own Regular Web Application client ID |
| `AUTH0_CLIENT_SECRET` | Articulate's client secret; supply only via deployment secrets |
| `ARTICULATE_ALLOWED_EMAILS` | Comma-separated approved email addresses; whitespace is trimmed and comparison is case-insensitive |
| `ARTICULATE_BASE_URL` | Exact post-logout return URL, e.g. `https://ARTICULATE_HOST/` (defaults to `http://localhost:8080/` for development) |

An authenticated identity must have an email claim, `email_verified=true`, and
an address in the allowlist. Missing/empty allowlists deny everyone. Missing,
unverified or unlisted email claims receive the same generic access-denied
response, without an authenticated application session. Auth0 tenant membership
or roles alone do not grant access. Restart/redeploy after changing the allowlist;
existing sessions must also be invalidated (a restart clears the in-memory sessions).

**Shared-data limitation:** every admitted user can access the same articles and
transcripts. There is no per-user ownership, partitioning or isolation. Public
share links intentionally remain available without login; treat those URLs as
public links.

### Auth0 dashboard setup

In the shared tenant's Auth0 Dashboard, open **Applications → Applications →
Create Application → Regular Web Applications**, then configure Articulate's own
application under **Settings**:

- Allowed Callback URLs: `https://ARTICULATE_HOST/login/oauth2/code/auth0`
- Allowed Logout URLs: `https://ARTICULATE_HOST/` (must exactly match
  `ARTICULATE_BASE_URL`, including the trailing slash)
- For local development, also allow `http://localhost:8080/login/oauth2/code/auth0`
  and `http://localhost:8080/` respectively.
- Enable Authorization Code grant and confidential client authentication. Use
  the application's Domain/issuer, Client ID and Client Secret for the variables
  above; the issuer must match the tokens' issuer.
- Enable OIDC RP-initiated logout discovery in the tenant if needed: its
  `/.well-known/openid-configuration` must advertise `end_session_endpoint`.
  The POST `/logout` form includes CSRF protection, clears the local session and
  redirects to that endpoint with an ID-token hint and configured return URL.
  Without an advertised endpoint, Spring can only perform local logout.

Auth0 owns passwords, email verification, MFA and recovery. No browser Auth0 SDK,
SPA origins or custom token validation is needed. Provider-specific settings stay
in Spring's OAuth2 client configuration, so a standards-compliant OIDC provider
with end-session discovery can be substituted.

### Reverse proxy and deployment security

`server.forward-headers-strategy=framework` lets Spring use Traefik's forwarded
host, scheme and port for the external HTTPS callback and saved-request URLs.
Only expose the app through the trusted proxy: restrict direct access to the
container port and have the edge proxy strip/overwrite client-supplied forwarding
headers. Do not enable Traefik's insecure forwarded-header trust mode. Set
`ARTICULATE_BASE_URL=https://ARTICULATE_HOST/` and keep secure cookies enabled.
Do not enable request/security debug logging in production or log tokens,
session cookies, secrets or identity claims.

### Verification

Offline tests (no tenant or real credentials required):

```shell
mvn -B -Dtest=SecurityIntegrationTest,EmailAllowlistOidcUserServiceTest test
mvn -B test
```

Manual smoke test with the dashboard configured above:

1. In a private browser, check `/`, `/app.css`, and an existing `/share/ARTICLE_ID`
   without logging in.
2. Visit `/generate?url=YOUTUBE_URL` or `/articles/ARTICLE_ID`. Confirm Auth0
   receives a `code` request with the external HTTPS callback, not an internal
   HTTP/container address.
3. Sign in with a verified allowlisted identity. Confirm the original URL and
   query are restored; a direct login from `/` defaults to `/articles`.
4. Repeat with unlisted and unverified identities; expect the same generic 403
   and no access to `/articles`. With an empty allowlist, all logins must fail.
5. Submit Logout and confirm the provider logout endpoint is visited and returns
   to `ARTICULATE_BASE_URL`. Protected URLs must require login again. Verify the
   session cookie is Secure, HttpOnly and SameSite=Lax on HTTPS.
6. Confirm a state-changing POST without a CSRF token is rejected. Test through
   Traefik as well as local development; never share token URLs/cookies in logs.

## Browser bookmarklet (production)

Use this bookmarklet to send the current YouTube page (or a pasted YouTube URL) directly to Articulate with the URL prefilled:

```text
javascript:(()=>{const host=u=>{try{return new URL(u).hostname.toLowerCase().replace(/^www\./,'')}catch{return''}};const isYt=u=>['youtube.com','m.youtube.com','music.youtube.com','youtu.be'].includes(host(u));let y=isYt(location.href)?location.href:prompt('Paste YouTube URL');if(!y)return;if(!isYt(y)){alert('Please provide a valid YouTube URL.');return;}location.href='https://articulate.me.uk/generate?url='+encodeURIComponent(y);})();
```

For iPhone setup, see this guide on creating a share shortcut:

- [Create iPhone shortcut for sharing links](https://robintegg.com/2025/05/11/create-iphone-shortcut-for-sharing-links)

## Docker + deploy4j release flow

This repository now follows the same deployment approach as yorkshire-golf:

1. Build and package the app (also builds Docker image via Maven plugin)

```shell
mvn -B package --file pom.xml
```

2. Push the release Docker image

```shell
mvn -B docker:push --file pom.xml
```

3. Deploy a specific version with deploy4j

```shell
deploy4j deploy --version=0.0.1
```

Configuration files:

- Docker image build: `Dockerfile` + `pom.xml` (`io.fabric8:docker-maven-plugin`)
- deploy4j runtime config: `config/deploy.yml`

Configure these values in the deploying machine's gitignored `.deploy4j/secrets`
file or environment:

- `DOCKER_USERNAME`
- `DOCKER_PASSWORD`
- `PRIVATE_KEY`
- `PRIVATE_KEY_PASSPHRASE`
- `GEMINI_API_KEY`
- `SUPADATA_API_KEY`
- `AUTH0_ISSUER_URI`
- `AUTH0_CLIENT_ID`
- `AUTH0_CLIENT_SECRET`
- `ARTICULATE_ALLOWED_EMAILS`
- `ARTICULATE_BASE_URL`
- `PORKBUN_API_KEY`
- `PORKBUN_SECRET_API_KEY`

The configured host uses a Tailscale address; the deploying machine needs
tailnet access. The service is available at `https://articulate.rebelcraft.dev`
to clients that can reach the host. Traefik uses Porkbun DNS-01 for Let's
Encrypt certificates; enable API access for `rebelcraft.dev` in Porkbun and
provide the Porkbun credentials to Traefik, not the application. No public
inbound access is required for DNS-01.

Traefik is shared with Storybook Uploader. Its configuration is pinned to
`v3.6.2` and uses recursive DNS propagation checks because the host network
intercepts direct authoritative DNS queries. Recursive checks and Let's Encrypt
validation remain enabled. Keep the two services' Traefik configurations
aligned; recreating Traefik briefly interrupts both, and a normal deployment
does not recreate an existing Traefik container to apply configuration changes.

## Move persisted data to another host

Articulate stores articles and transcripts under `articulate.data.dir`. The
default is `.data` relative to the application's working directory; the
deployment in `config/deploy.yml` uses the host directory `/articulate-data`.
The following Linux commands archive the entire directory, including hidden
files and empty directories. They require SSH access, GNU tar, `sha256sum`,
`scp`, and enough disk space on both hosts. Use an account that can read the
source and write the destination; the source account also needs SSH access to
the destination. Replace the example paths and destination address.

Stop Articulate on **both** hosts first and keep it stopped until the restore is
finished. Identify the correct service or container for each deployment before
stopping it; also stop any automatic restarts or deployments during the move.
Otherwise writes can be missed or the destination can change during extraction.

1. On the source host, in an SSH shell, create a private temporary archive
   outside the data directory. If your data directory is under `/tmp`, choose a
   different temporary location outside it. Run the block as a unit:

   ```sh
   set -eu
   DATA_DIR=/articulate-data
   umask 077
   BACKUP_DIR=$(mktemp -d /tmp/articulate-export.XXXXXXXX)
   tar -C "$DATA_DIR" -czf "$BACKUP_DIR/articulate-data.tar.gz" .
   (cd "$BACKUP_DIR" && sha256sum articulate-data.tar.gz > articulate-data.tar.gz.sha256)
   printf 'Source archive directory: %s\n' "$BACKUP_DIR"
   cat "$BACKUP_DIR/articulate-data.tar.gz.sha256"
   ```

2. On the destination host, in a separate SSH shell, create a private
   temporary directory outside the destination data directory. Record the
   printed path and keep this shell open for the restore.

   ```sh
   set -eu
   umask 077
   BACKUP_DIR=$(mktemp -d /tmp/articulate-import.XXXXXXXX)
   printf 'Destination archive directory: %s\n' "$BACKUP_DIR"
   ```

3. Back in the source shell, copy both files to that destination directory,
   substituting the destination SSH user, host and printed directory path:

   ```sh
   scp "$BACKUP_DIR/articulate-data.tar.gz" \
       "$BACKUP_DIR/articulate-data.tar.gz.sha256" \
       DESTINATION_USER@DESTINATION_HOST:DESTINATION_ARCHIVE_DIRECTORY/
   ```

4. In the destination shell, restore into the existing, **empty** data
   directory. This checks the transferred archive before extracting and refuses
   a nonempty destination. Set `DATA_DIR` to the actual host directory mounted
   by the destination deployment, then run the block as a unit:

   ```sh
   DATA_DIR=/articulate-data
   (cd "$BACKUP_DIR" && sha256sum -c articulate-data.tar.gz.sha256)
   test -d "$DATA_DIR"
   test ! -L "$DATA_DIR"
   find "$DATA_DIR" -mindepth 1 -maxdepth 1 -print -quit > "$BACKUP_DIR/destination-contents"
   if test -s "$BACKUP_DIR/destination-contents"; then
     echo "Destination is not empty; restore aborted." >&2
     exit 1
   fi
   tar --keep-old-files --no-same-owner --no-same-permissions \
       -xzf "$BACKUP_DIR/articulate-data.tar.gz" -C "$DATA_DIR"
   ```

   The checksum detects accidental corruption, not malicious changes; only
   extract an archive you created and transferred from a trusted source. Tar
   preserves symlinks rather than copying their targets, so separately migrate
   any data referenced outside the data directory. Extraction is not atomic:
   if it fails or is interrupted, leave the service stopped and inspect and
   remove only the partial restore before retrying into an empty directory.

5. Ensure the restored files and directories are readable and writable by the
   destination container's user; set ownership and permissions appropriate to
   that deployment. Configure API keys, OIDC credentials and email allowlist,
   TLS and other deployment settings separately: they are not in the archive.
   Start the destination service and check that existing articles, including
   their transcript links, are accessible before switching traffic. Keep the
   source data and archive until verification is complete.

The archive is unencrypted and may contain sensitive content. Protect it and
its checksum during transfer and storage. Once no longer needed, remove only
the named archive and checksum files on each host and remove the temporary
directory; the destination directory also contains `destination-contents`.
