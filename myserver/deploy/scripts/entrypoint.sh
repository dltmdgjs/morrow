#!/bin/sh
set -eu

case "${1:-serve}" in
  serve)
    # No external classpath or import files in the normal application process.
    exec java -Xms64m -Xmx384m -XX:MaxMetaspaceSize=192m \
      -jar /opt/morrow/app.jar
    ;;
  bootstrap-empty-db)
    exec java -Xms16m -Xmx48m \
      -cp /opt/morrow/bootstrap:/opt/morrow/mysql-driver.jar EmptyDatabaseBootstrap
    ;;
  *)
    printf '%s\n' 'Unsupported startup mode.' >&2
    exit 64
    ;;
esac
