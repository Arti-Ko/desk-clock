"""Читает ZIP по HTTP Range, не скачивая целиком.

python3 -I remotezip.py URL list
python3 -I remotezip.py URL get ИМЯ_В_АРХИВЕ ПУТЬ_НА_ДИСКЕ

URL — уже конечный: urllib в Python 3.9 не идёт по редиректу 308, поэтому сначала
FINAL=$(curl -s -o /dev/null -r 0-0 -L -w '%{url_effective}' "$URL").
"""
import io
import sys
import time
import urllib.request
import zipfile

AGENT = "curl/8.7.1"

class RemoteFile(io.RawIOBase):
    def __init__(self, url):
        self.url = url
        self.pos = 0
        request = urllib.request.Request(url, headers={"Range": "bytes=0-0", "User-Agent": AGENT})
        with urllib.request.urlopen(request, timeout=60) as response:
            self.size = int(response.headers["Content-Range"].split("/")[-1])

    def seekable(self):
        return True

    def readable(self):
        return True

    def tell(self):
        return self.pos

    def seek(self, offset, whence=0):
        self.pos = {0: offset, 1: self.pos + offset, 2: self.size + offset}[whence]
        return self.pos

    def read(self, count=-1):
        if count < 0:
            count = self.size - self.pos
        if count == 0 or self.pos >= self.size:
            return b""
        end = min(self.pos + count, self.size) - 1
        for attempt in range(8):
            try:
                request = urllib.request.Request(self.url, headers={"Range": f"bytes={self.pos}-{end}", "User-Agent": AGENT})
                with urllib.request.urlopen(request, timeout=120) as response:
                    data = response.read()
                if len(data) == end - self.pos + 1:
                    self.pos += len(data)
                    return data
            except Exception as error:  # сервер обрывает соединения — повторяем кусок
                print(f"повтор {attempt + 1}: {error}", file=sys.stderr)
            time.sleep(2)
        raise IOError("кусок не скачался")

    def readinto(self, buffer):
        data = self.read(len(buffer))
        buffer[: len(data)] = data
        return len(data)


def main():
    url, command = sys.argv[1], sys.argv[2]
    archive = zipfile.ZipFile(io.BufferedReader(RemoteFile(url), buffer_size=4 * 1024 * 1024))
    if command == "list":
        for info in archive.infolist():
            print(f"{info.file_size:>12} {info.compress_type} {info.filename}")
    elif command == "get":
        name, target = sys.argv[3], sys.argv[4]
        with archive.open(name) as source, open(target, "wb") as out:
            while chunk := source.read(8 * 1024 * 1024):
                out.write(chunk)
        print("сохранено", target)


if __name__ == "__main__":
    main()
