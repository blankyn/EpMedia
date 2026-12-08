#!/usr/bin/env python3
"""Rebuild the JNI executor against pinned FFmpeg 4.2.2 and bundled ABI libraries.

Usage: python3 scripts/build_native.py --ndk /path/to/android-ndk-r21e
Only libffmpeg-exec.so is replaced; the FFmpeg codec libraries stay bundled.
"""
import argparse
import hashlib
import os
from pathlib import Path
import platform
import shutil
import subprocess
import tarfile
import urllib.request

ROOT = Path(__file__).resolve().parents[1]
ARCHIVE_SHA256 = 'cb754255ab0ee2ea5f66f8850e1bd6ad5cac1cd855d0a2f4990fb8c668b0d29c'
ABIS = {
    'armeabi-v7a': ('arm', 'armv7a-linux-androideabi'),
    'arm64-v8a': ('aarch64', 'aarch64-linux-android'),
    'x86_64': ('x86_64', 'x86_64-linux-android'),
}
SOURCES = ['Jni_FFmpegCmd.c', 'cmdutils.c', 'ffmpeg_filter.c', 'ffmpeg_opt.c',
           'ffmpeg_hw.c', 'ffmpeg.c', 'ffmpeg_thread.c']


def run(command, cwd, log):
    with log.open('w') as output:
        result = subprocess.run([str(x) for x in command], cwd=cwd,
                                stdout=output, stderr=subprocess.STDOUT)
    if result.returncode:
        raise RuntimeError(f'Command failed; see {log}\n{log.read_text()[-5000:]}')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--ndk', default=os.environ.get('ANDROID_NDK_HOME'), required=not os.environ.get('ANDROID_NDK_HOME'))
    parser.add_argument('--work-dir', type=Path, default=ROOT / 'build/native')
    parser.add_argument('--archive', type=Path, help='Previously downloaded FFmpeg 4.2.2 archive')
    args = parser.parse_args()
    host = 'darwin-x86_64' if platform.system() == 'Darwin' else 'linux-x86_64'
    toolchain = Path(args.ndk).resolve() / 'toolchains/llvm/prebuilt' / host / 'bin'
    work = args.work_dir.resolve()
    work.mkdir(parents=True, exist_ok=True)
    archive = args.archive or work / 'ffmpeg-4.2.2.tar.xz'
    if not archive.exists():
        urllib.request.urlretrieve('https://ffmpeg.org/releases/ffmpeg-4.2.2.tar.xz', archive)
    if hashlib.sha256(archive.read_bytes()).hexdigest() != ARCHIVE_SHA256:
        raise RuntimeError('FFmpeg archive checksum mismatch')
    source = work / 'ffmpeg-4.2.2'
    if not source.exists():
        with tarfile.open(archive) as package:
            for member in package.getmembers():
                destination = (work / member.name).resolve()
                if not destination.is_relative_to(work) or member.issym() or member.islnk():
                    raise RuntimeError('Unsafe archive entry')
            package.extractall(work)
    for abi, (arch, triple) in ABIS.items():
        print(f'Building {abi}', flush=True)
        build = work / abi
        build.mkdir(exist_ok=True)
        # Local quote includes must resolve generated per-ABI configuration.
        for path in (ROOT / 'app/jnicode/jni').iterdir():
            if path.suffix in ('.c', '.h') and path.name != 'config.h':
                shutil.copy2(path, build / path.name)
        shutil.copy2(source / 'fftools/ffmpeg_hw.c', build / 'ffmpeg_hw.c')
        cc = toolchain / f'{triple}21-clang'
        configure = [source / 'configure', '--enable-cross-compile', '--target-os=android',
                     f'--arch={arch}', f'--cc={cc}', f'--cxx={cc}++',
                     '--disable-static', '--enable-shared', '--disable-doc', '--disable-programs',
                     '--disable-autodetect', '--disable-avdevice', '--disable-x86asm',
                     '--enable-jni', '--enable-mediacodec']
        for name in ('ar', 'nm', 'ranlib', 'strip'):
            configure.append(f'--{name}={toolchain / ("llvm-" + name)}')
        run(configure, build, build / 'configure.log')
        run(['sh', source / 'ffbuild/version.sh', source, 'libavutil/ffversion.h'],
            build, build / 'version.log')
        libs = ROOT / 'joevideolib/libs' / abi
        compile_command = [cc, '-shared', '-fPIC', '-O2', '-std=c11', '-D_GNU_SOURCE', '-DANDROID',
                           '-Wno-deprecated-declarations', '-Werror=implicit-function-declaration',
                           '-Wl,--no-undefined', '-Wl,-soname,libffmpeg-exec.so',
                           f'-I{build}', f'-I{source}', *[build / name for name in SOURCES],
                           f'-L{libs}', '-lavcodec', '-lavfilter', '-lavformat', '-lavutil',
                           '-lswresample', '-lswscale', '-lavdevice', '-lpostproc',
                           '-lm', '-lz', '-llog', '-landroid', '-o', build / 'libffmpeg-exec.so']
        run(compile_command, build, build / 'compile.log')
        run([toolchain / 'llvm-strip', '--strip-unneeded', build / 'libffmpeg-exec.so'],
            build, build / 'strip.log')
    # Replace packaged executors only after every ABI links successfully.
    for abi in ABIS:
        shutil.copy2(work / abi / 'libffmpeg-exec.so', ROOT / 'joevideolib/libs' / abi / 'libffmpeg-exec.so')
    print('Updated all three packaged JNI executors', flush=True)


if __name__ == '__main__':
    main()
