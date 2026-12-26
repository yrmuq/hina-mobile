#!/usr/bin/env bash
set -euo pipefail

aapt="${ANDROID_HOME:?}/build-tools/36.0.0/aapt2"
check_package() {
    local variant=$1 id=$2 label=$3 badging manifest
    local files=(build/outputs/apk/"$variant"/*.apk)
    test "${#files[@]}" -eq 1
    badging=$("$aapt" dump badging "${files[0]}")
    grep -F "package: name='$id'" <<<"$badging"
    grep -Fx "application-label:'$label'" <<<"$badging"
    manifest=$("$aapt" dump xmltree "${files[0]}" --file AndroidManifest.xml)
    for suffix in camera firebaseinitprovider androidx-startup MainActivityRound MainActivitySquare; do
        grep -Fq "=\"$id.$suffix\"" <<<"$manifest"
    done
    grep -Fq '="dev.hina.MainActivity"' <<<"$manifest"
}

check_package release io.github.yrmuq.hina.mobile Hina
check_package dev io.github.yrmuq.hina.mobile.dev 'Hina Dev'
