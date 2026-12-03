"""Build the pinned JSch jar with a larger TCP forwarding receive window."""

import argparse
from pathlib import Path
import subprocess
import tempfile
from zipfile import ZipFile


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--javac', required=True)
    parser.add_argument('--jar', type=Path, required=True)
    parser.add_argument('--sources', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()

    channel = 'com/jcraft/jsch/ChannelDirectTCPIP'
    old = 'private static final int LOCAL_WINDOW_SIZE_MAX = 0x20000;'
    new = 'private static final int LOCAL_WINDOW_SIZE_MAX = 0x100000;'
    with ZipFile(args.sources) as sources:
        java = sources.read(channel + '.java').decode('utf-8')
    if java.count(old) != 1:
        raise ValueError('Unexpected JSch TCP receive-window declaration')

    with tempfile.TemporaryDirectory() as directory:
        work = Path(directory)
        source = work / 'ChannelDirectTCPIP.java'
        source.write_text(java.replace(old, new), encoding='utf-8')
        subprocess.run([args.javac, '-encoding', 'UTF-8', '--release', '8',
                        '-classpath', str(args.jar.resolve()), '-d', str(work),
                        str(source)], check=True)
        compiled = (work / (channel + '.class')).read_bytes()
        with ZipFile(args.jar) as original, ZipFile(args.output, 'w') as output:
            if original.namelist().count(channel + '.class') != 1:
                raise ValueError('Unexpected JSch TCP channel class layout')
            for entry in original.infolist():
                data = compiled if entry.filename == channel + '.class' else original.read(entry)
                output.writestr(entry, data)


if __name__ == '__main__':
    main()
