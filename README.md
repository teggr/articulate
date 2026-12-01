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
| Backend  | Java 21, Spring Boot 3.5, Spring AI 1.0       |
| AI model | Gemini 2.5 Flash (via OpenAI-compatible API)  |

## Prerequisites

- Java 21+
- Maven 3.9+
- A [Google AI Studio](https://aistudio.google.com/) API key (free tier available)
- A [Supadata](https://supadata.ai/) API key for transcript retrieval

## Running locally

```bash
cd backend
GEMINI_API_KEY=your-key-here \
SUPADATA_API_KEY=your-key-here \
SPRING_SECURITY_USER_NAME=articulate \
SPRING_SECURITY_USER_PASSWORD=change-me \
ARTICULATE_REMEMBER_ME_KEY=replace-with-a-stable-secret \
mvn spring-boot:run
```

Or export the environment variable first:

```bash
export GEMINI_API_KEY=your-key-here
export SUPADATA_API_KEY=your-key-here
export SPRING_SECURITY_USER_NAME=articulate
export SPRING_SECURITY_USER_PASSWORD=change-me
export ARTICULATE_REMEMBER_ME_KEY=replace-with-a-stable-secret
cd backend && mvn spring-boot:run
```

Then open `http://localhost:8080/` for the public landing page.
The article generator UI is at `http://localhost:8080/generate` and requires authentication.
Spring Security will require authentication for `/generate` and API endpoints using the configured username and password.
If the remember-me box is selected at login, the session stays signed in for 30 days. Set `ARTICULATE_REMEMBER_ME_KEY` to keep remember-me tokens valid across application restarts.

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
- `SPRING_SECURITY_USER_NAME`
- `SPRING_SECURITY_USER_PASSWORD`
- `ARTICULATE_REMEMBER_ME_KEY`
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
   that deployment. Configure API keys, login credentials, remember-me key,
   TLS and other deployment settings separately: they are not in the archive.
   Start the destination service and check that existing articles, including
   their transcript links, are accessible before switching traffic. Keep the
   source data and archive until verification is complete.

The archive is unencrypted and may contain sensitive content. Protect it and
its checksum during transfer and storage. Once no longer needed, remove only
the named archive and checksum files on each host and remove the temporary
directory; the destination directory also contains `destination-contents`.
