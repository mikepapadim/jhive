# syntax=docker/dockerfile:1
# Needs the NVIDIA container toolkit: docker run --gpus all -p 8080:8080 jhive
FROM maven:3.9-eclipse-temurin-25 AS build
WORKDIR /src
COPY pom.xml .
RUN mvn -q -B dependency:go-offline || true
COPY src src
RUN mvn -q -B package -DskipTests

# TornadoVM compiles its kernels with NVRTC, and gravity runs on cuFFT. Both are part of the CUDA toolkit.
FROM nvidia/cuda:13.0.1-base-ubuntu24.04 AS cuda
RUN apt-get update && apt-get install -y --no-install-recommends cuda-nvrtc-dev-13-0 libcufft-13-0

FROM eclipse-temurin:25-jdk-noble
COPY --from=cuda /usr/local/cuda/targets/x86_64-linux/lib/libnvrtc*.so* /usr/local/cuda/targets/x86_64-linux/lib/libcufft.so* /usr/local/cuda/lib64/
ENV LD_LIBRARY_PATH=/usr/local/cuda/lib64 CUDA_PATH=/usr/local/cuda NVIDIA_DRIVER_CAPABILITIES=compute,utility
# The volumes take their owner from these directories.
RUN useradd -m jhive && install -d -o jhive -g jhive /home/jhive/.jhive /home/jhive/.cache /home/jhive/app
USER jhive
WORKDIR /home/jhive/app
COPY --from=build --chown=jhive /src/target/quarkus-app/ ./
# Records the AOT cache with this image's JDK. There is no GPU during a build, so this run uses the CPU.
RUN java --enable-native-access=ALL-UNNAMED --add-modules jdk.incubator.vector -XX:+UseCompactObjectHeaders -XX:AOTCacheOutput=jhive.aot \
      -Djhive.gpu=false -Djhive.llm.enabled=false -Djhive.learn.enabled=false -jar quarkus-run.jar & \
    pid=$!; sleep 8; kill $pid; wait $pid; test -s jhive.aot
VOLUME /home/jhive/.jhive /home/jhive/.cache
EXPOSE 8080
CMD ["java", "--enable-native-access=ALL-UNNAMED", "--add-modules", "jdk.incubator.vector", "-XX:+UseCompactObjectHeaders", "-XX:AOTCache=jhive.aot", "-jar", "quarkus-run.jar"]
