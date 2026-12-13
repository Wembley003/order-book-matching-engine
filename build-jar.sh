#!/usr/bin/env bash
# Empaqueta el jar ejecutable con la herramienta `jar` del JDK.
# (maven-jar-plugin no se usa: sus dependencias no estan en el repo local
#  de Maven y Maven Central no es alcanzable desde esta VM.)
set -euo pipefail
cd "$(dirname "$0")"
export JAVA_HOME="${JAVA_HOME:-$HOME/workspace/jdk17}"
export TMPDIR="$PWD/.tmp"
./mvnw -o -Dmaven.repo.local=/home/hatch/.m2/repository -Djava.io.tmpdir="$PWD/.tmp" test
mkdir -p target
"$JAVA_HOME/bin/jar" --create --file target/order-book-matching-engine-1.0.0.jar \
  --main-class com.wembleyibarra.orderbook.Main -C target/classes .
echo "jar listo: target/order-book-matching-engine-1.0.0.jar"
