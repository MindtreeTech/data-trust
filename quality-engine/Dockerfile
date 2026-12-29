# DataTrust quality engine. Build context = REPO ROOT (it copies quality-rules/ and estate/files/):
#   docker build -f quality-engine/Dockerfile -t datatrust-quality-engine .
# pymssql talks TDS directly, so no ODBC driver is needed.
FROM python:3.12-slim-bookworm

ENV PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1 PIP_NO_CACHE_DIR=1 PIP_DISABLE_PIP_VERSION_CHECK=1 \
    GX_ANALYTICS_ENABLED=False \
    ENGINE_MODE=local RULES_DIR=/app/quality-rules ESTATE_GENERATOR=/app/estate/files/generate_files.py \
    LAKE_ROOT=/data/lake ESTATE_FILES=/data/estate

WORKDIR /app
COPY quality-engine/pyproject.toml quality-engine/README.md ./quality-engine/
COPY quality-engine/datatrust_quality ./quality-engine/datatrust_quality
RUN pip install "./quality-engine[local]"

COPY quality-rules ./quality-rules
COPY estate/files/generate_files.py ./estate/files/generate_files.py

ARG GIT_COMMIT=local
ENV GIT_COMMIT=${GIT_COMMIT}

# Non-root. The lake and estate volumes are shared with the lakehouse container (uid 1000).
RUN useradd --uid 1000 --create-home --shell /usr/sbin/nologin engine \
 && mkdir -p /data/lake /data/estate && chown -R 1000:1000 /data
USER 1000
VOLUME ["/data/lake", "/data/estate"]

# Fails fast in CI if the rules do not validate.
RUN dt-quality validate

CMD ["dt-quality", "run"]
