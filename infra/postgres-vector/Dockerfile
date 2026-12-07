# Keep the existing PostgreSQL major, patch, libc and data directory layout.
FROM postgres:17.12-alpine AS extension
ARG VECTOR_COMMIT=f37c13f68b57d2c3472b2214fbcff699d6d34876
RUN apk add --no-cache build-base clang21 llvm21-dev git \
 && git clone https://github.com/pgvector/pgvector.git /tmp/pgvector \
 && cd /tmp/pgvector && git checkout "$VECTOR_COMMIT" \
 && make OPTFLAGS="" && make install DESTDIR=/extension
FROM postgres:17.12-alpine
# Preserve the official entrypoint interface while removing the vulnerable Go gosu binary.
RUN apk add --no-cache su-exec \
 && rm /usr/local/bin/gosu \
 && ln -s /sbin/su-exec /usr/local/bin/gosu \
 && gosu postgres true
COPY --from=extension /extension/ /
