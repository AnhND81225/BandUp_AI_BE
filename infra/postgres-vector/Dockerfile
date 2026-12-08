# Keep the existing PostgreSQL major, patch, libc and data directory layout.
FROM postgres:17.12-alpine AS extension
ARG VECTOR_COMMIT=f37c13f68b57d2c3472b2214fbcff699d6d34876
RUN apk add --no-cache build-base clang llvm-dev git \
 && git clone https://github.com/pgvector/pgvector.git /tmp/pgvector \
 && cd /tmp/pgvector && git checkout "$VECTOR_COMMIT" \
 && make OPTFLAGS="" CLANG=clang LLVM_CONFIG=llvm-config LLVM_BINPATH="$(llvm-config --bindir)" && make install CLANG=clang LLVM_CONFIG=llvm-config LLVM_BINPATH="$(llvm-config --bindir)" DESTDIR=/extension
FROM postgres:17.12-alpine
# Preserve the official entrypoint interface while removing the vulnerable Go gosu binary.
RUN apk add --no-cache su-exec \
 && rm /usr/local/bin/gosu \
 && sed -i 's/exec gosu /exec su-exec /g' /usr/local/bin/docker-entrypoint.sh /usr/local/bin/docker-ensure-initdb.sh \
 && su-exec postgres true
COPY --from=extension /extension/ /
