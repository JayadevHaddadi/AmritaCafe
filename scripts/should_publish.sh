#!/usr/bin/env bash
# Prints publish=true if the versionCode in app/build.gradle has no release yet, else publish=false.
# Fails if the app changed since that release, because the change would never reach the tablets.
set -euo pipefail

version=$(grep 'versionCode' app/build.gradle | head -1 | tr -dc '0-9')
repo=${GITHUB_REPOSITORY:-JayadevHaddadi/AmritaCafe}

if response=$(gh api "repos/$repo/releases/tags/$version" --jq .tag_name 2>&1); then
  # Apps Script files and tests are not part of the APK.
  if ! git diff --quiet "refs/tags/$version" HEAD -- app/build.gradle app/src/main ':!*.gs'; then
    echo "::error::App code changed but versionCode is still $version. Raise it in app/build.gradle." >&2
    exit 1
  fi
  echo "Release $version already exists and the app is unchanged: nothing to publish." >&2
  echo "publish=false"
elif [[ $response == *"HTTP 404"* ]]; then
  echo "New version $version: building a beta." >&2
  echo "publish=true"
else
  echo "::error::Could not check for release $version: $response" >&2
  exit 1
fi
