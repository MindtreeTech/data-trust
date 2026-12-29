# DataTrust lakehouse (PySpark 4 + Delta Lake). Build context = lakehouse/:
#   docker build -t datatrust-lakehouse lakehouse
FROM python:3.12-slim-bookworm

# Java 17 for Spark 4.0 (default-jre-headless is OpenJDK 17 on Debian 12).
RUN apt-get update \
 && apt-get install -y --no-install-recommends default-jre-headless procps \
 && rm -rf /var/lib/apt/lists/*
ENV JAVA_HOME=/usr/lib/jvm/default-java \
    PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1 PIP_NO_CACHE_DIR=1 PIP_DISABLE_PIP_VERSION_CHECK=1 \
    PYSPARK_PYTHON=python PYSPARK_DRIVER_PYTHON=python \
    SPARK_JARS_DIR=/opt/spark-jars LAKE_ROOT=/data/lake LAKEHOUSE_MODE=local

WORKDIR /app
COPY requirements.txt .
RUN pip install -r requirements.txt

# Delta + SQL Server JDBC jars at build time, SHA-1 verified (no network needed at run time).
COPY scripts ./scripts
RUN python scripts/fetch_jars.py /opt/spark-jars

COPY pyproject.toml README.md ./
COPY datatrust_lakehouse ./datatrust_lakehouse
RUN pip install --no-deps .

# Non-root; the lake volume is shared with the quality engine (uid 1000).
RUN useradd --uid 1000 --create-home --shell /usr/sbin/nologin lake \
 && mkdir -p /data/lake && chown 1000:1000 /data/lake
USER 1000
VOLUME ["/data/lake"]
CMD ["dt-lakehouse", "run"]
