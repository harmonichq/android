# The records server (docs/records-server.md). Built from the repository's root, after ./gradlew :harmonic-server:installDist.
# It needs /data to write to, and /tmp from which sqlite-jdbc runs its library. Everything else can be read-only.
FROM eclipse-temurin:21-jre-noble@sha256:24993b031606539deb2743c4623a63285995177fcabbf8f99378a241dddab5f7

COPY harmonic-server/build/install/harmonic-server/lib /app/lib
COPY --chmod=0755 harmonic-server/records /usr/local/bin/records
RUN install -d -o 10001 -g 10001 -m 0700 /data

USER 10001:10001
VOLUME /data
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=10s --start-period=20s --retries=3 CMD ["records", "health"]
ENTRYPOINT ["records"]
