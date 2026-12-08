#!/bin/sh
set -eu
repo_dir=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
test_dir=$(mktemp -d "${TMPDIR:-/tmp}/epmedia-native-test.XXXXXX")
trap 'rm -rf "$test_dir"' EXIT
"${CC:-cc}" -std=c11 -D_GNU_SOURCE -Wall -Wextra -Werror -g \
    -fsanitize=address,undefined -pthread \
    -I"$repo_dir/app/jnicode/jni" \
    "$repo_dir/app/jnicode/jni/ffmpeg_thread.c" \
    "$repo_dir/app/jnicode/tests/ffmpeg_thread_test.c" -o "$test_dir/thread-test"
"$test_dir/thread-test"
