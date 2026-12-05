FROM docker.io/library/maven:3.9.11-eclipse-temurin-17 AS build
WORKDIR /build
# Leaf 1.0.1 sources, pinned by commit AND archive checksum.
ADD https://codeload.github.com/Meituan-Dianping/Leaf/tar.gz/86a6441d263497b9f9ee321de13422b9c63f0c06 /tmp/leaf.tar.gz
RUN echo 'f92c0955e817685b2006fd265b271577e6cf6e9f1c763751257b0a39f66c0cca  /tmp/leaf.tar.gz' | sha256sum -c - \
    && mkdir /tmp/leaf \
    && tar -xzf /tmp/leaf.tar.gz -C /tmp/leaf --strip-components=1
COPY pom.xml ./pom.xml
COPY src ./src
# Compile only unchanged Leaf segment core and its required types; exclude Snowflake/ZooKeeper.
RUN mkdir -p src/main/java/com/sankuai/inf/leaf/common src/main/resources/META-INF \
    && cp /tmp/leaf/leaf-core/src/main/java/com/sankuai/inf/leaf/IDGen.java src/main/java/com/sankuai/inf/leaf/ \
    && cp /tmp/leaf/leaf-core/src/main/java/com/sankuai/inf/leaf/common/Result.java /tmp/leaf/leaf-core/src/main/java/com/sankuai/inf/leaf/common/Status.java src/main/java/com/sankuai/inf/leaf/common/ \
    && cp -r /tmp/leaf/leaf-core/src/main/java/com/sankuai/inf/leaf/segment src/main/java/com/sankuai/inf/leaf/ \
    && cp /tmp/leaf/LICENSE src/main/resources/META-INF/Leaf-LICENSE \
    && printf 'Meituan-Dianping/Leaf\nhttps://github.com/Meituan-Dianping/Leaf\nCommit: 86a6441d263497b9f9ee321de13422b9c63f0c06\nUnmodified segment core; Taobay supplies the HTTP and datasource adapter.\n' > src/main/resources/META-INF/Leaf-NOTICE
RUN mvn -B -ntp package

FROM docker.io/library/eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /build/target/leaf-service-0.0.1-SNAPSHOT.jar app.jar
USER 10001:10001
EXPOSE 9115
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
