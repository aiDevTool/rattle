# x86-64 Linux for bootstrapping the Rattle compiler (rattle/README.md, "Building from source").
FROM --platform=linux/amd64 debian:stable-slim
# Rosetta hides AVX2 unless it is asked for, and Rattle needs it.
ENV ROSETTA_ADVERTISE_AVX=1 DEBIAN_FRONTEND=noninteractive
RUN apt-get update && apt-get install -y --no-install-recommends \
      build-essential ca-certificates curl git bash coreutils diffutils findutils file python3 xz-utils unzip zip procps time \
    && rm -rf /var/lib/apt/lists/*
RUN curl -fsSL https://github.com/bazelbuild/bazelisk/releases/latest/download/bazelisk-linux-amd64 -o /usr/local/bin/bazel \
    && chmod +x /usr/local/bin/bazel
RUN curl -fsSL https://sh.rustup.rs | sh -s -- -y --default-toolchain none --profile minimal
ENV PATH=/root/.cargo/bin:$PATH
WORKDIR /work
