///usr/bin/env -S -u TORNADOVM_HOME jbang "$0" "$@" ; exit $?
//JAVA 25+
//DESCRIPTION Fly along the way that a vector search takes through 224,482 Wikipedia articles. Quarkus, JVector, TornadoVM, jitNN
//DEPS io.quarkus:quarkus-bom:4.0.1@pom
//DEPS io.quarkus:quarkus-jackson
//DEPS io.quarkus:quarkus-websockets-next
//DEPS io.github.beehive-lab:tornado-api:8.3.1-jdk22plus
//DEPS io.github.beehive-lab:tornado-runtime:8.3.1-jdk22plus
//DEPS io.github.beehive-lab:tornado-drivers-cuda:8.3.1-jdk22plus
//DEPS io.github.beehive-lab:tornado-drivers-metal:8.3.1-jdk22plus
//DEPS io.github.beehive-lab:tornado-mlx:8.3.1-jdk22plus
//DEPS ai.beestream:jitnn-nn:0.3.0
//DEPS io.github.jbellis:jvector:4.1.0-rc.2
//SOURCES src/main/java/demo/hops/Articles.java
//SOURCES src/main/java/demo/hops/Cores.java
//SOURCES src/main/java/demo/hops/Data.java
//SOURCES src/main/java/demo/hops/Door.java
//SOURCES src/main/java/demo/hops/Graph.java
//SOURCES src/main/java/demo/hops/HereSocket.java
//SOURCES src/main/java/demo/hops/Kernels.java
//SOURCES src/main/java/demo/hops/Leave.java
//SOURCES src/main/java/demo/hops/Machine.java
//SOURCES src/main/java/demo/hops/Main.java
//SOURCES src/main/java/demo/hops/Reader.java
//SOURCES src/main/java/demo/hops/Space.java
//SOURCES src/main/java/demo/hops/World.java
//SOURCES src/main/java/demo/hops/WorldSocket.java
//FILES META-INF/resources/app.js=src/main/resources/META-INF/resources/app.js
//FILES META-INF/resources/index.html=src/main/resources/META-INF/resources/index.html
//FILES META-INF/resources/style.css=src/main/resources/META-INF/resources/style.css
//FILES application.properties=src/main/resources/application.properties
//COMPILE_OPTIONS -parameters
//RUNTIME_OPTIONS --enable-native-access=ALL-UNNAMED --add-opens java.base/java.lang=ALL-UNNAMED --add-modules jdk.incubator.vector -Xmx6g
