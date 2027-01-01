#!/bin/sh
# Builds the image and pushes it to the registry of the wildfire cluster.
# The tag is the version in pom.xml (YYYY.MM.DD, then .2, .3 for more builds on one day).
# Bump the version in pom.xml first: this script refuses to push over a tag that already exists.
set -e
cd "$(dirname "$0")"
TAG=$(sed -n 's:.*<version>\(.*\)</version>.*:\1:p' pom.xml | head -1)
IMAGE=repository.wildfire.thebaseline.be/stash
if docker manifest inspect "$IMAGE:$TAG" >/dev/null 2>&1; then
  echo "$IMAGE:$TAG already exists. Bump <version> in pom.xml." >&2
  exit 1
fi
docker build -t "$IMAGE:$TAG" .
docker push "$IMAGE:$TAG"
echo "pushed: $IMAGE:$TAG  -> put this tag in the deployment.yaml of the app's folder in wildfire and run install.sh there"
