# Stage 1: Build Frontend
FROM node:22-slim AS frontend-builder
WORKDIR /app/web
COPY web/package*.json ./
RUN npm install -g npm@11.7.0
RUN npm install
COPY web/ .
RUN npx svelte-kit sync
RUN npm run build

# Stage 2: Runtime
FROM python:3.14.11-slim
WORKDIR /app

# The version comes from the git tag that triggered the build (publish_docker.yml
# passes it); an untagged build honestly reports itself as "dev".
ARG JAMARR_VERSION=dev
ENV JAMARR_VERSION=$JAMARR_VERSION

# Install system dependencies
# ffmpeg is useful for audio manipulation if jamarr does any transcoding or analysis.
# metaflac (flac) adds a SEEKTABLE to transcoded FLAC: ffmpeg's flac muxer cannot
# write one, and without it browsers seek by estimation and stall on the jump.
RUN apt-get update && apt-get install -y ffmpeg flac && rm -rf /var/lib/apt/lists/*

# Install uv for dependency management (pinned; /bin is on PATH, so `uv run`
# still works for one-off commands inside the container)
COPY --from=ghcr.io/astral-sh/uv:0.13.14 /uv /uvx /bin/

# Install Python dependencies with uv
COPY pyproject.toml uv.lock ./
RUN uv sync --frozen --no-dev
ENV PATH="/app/.venv/bin:$PATH"

# Copy backend code and migrations
COPY app ./app
COPY scripts ./scripts
COPY migrations ./migrations

# Copy built frontend assets
COPY --from=frontend-builder /app/web/build ./web/build



# Expose port
EXPOSE 8111

# Command to run (host 0.0.0.0 is crucial for docker). The venv's bin is on
# PATH, so uvicorn runs directly, skipping `uv run`'s sync check at startup.
CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8111", "--loop", "asyncio"]
