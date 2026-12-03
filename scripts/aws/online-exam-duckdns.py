#!/usr/bin/python3
import ipaddress
import re
import stat
import sys
from pathlib import Path
from urllib.parse import urlencode
from urllib.request import HTTPRedirectHandler, ProxyHandler, Request, build_opener


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, *_):
        return None


def main():
    client = build_opener(ProxyHandler({}), NoRedirect())
    metadata = "http://169.254.169.254/latest/"

    def read(request, timeout=4):
        with client.open(request, timeout=timeout) as response:
            return response.read(1024).decode("ascii").strip()

    try:
        imds_token = read(Request(metadata + "api/token", method="PUT",
                                  headers={"X-aws-ec2-metadata-token-ttl-seconds": "60"}))
        headers = {"X-aws-ec2-metadata-token": imds_token}
        instance = read(Request(metadata + "meta-data/instance-id", headers=headers))
        if instance != "i-029e2e23717efcf26":
            raise ValueError()
        address = ipaddress.IPv4Address(read(Request(metadata + "meta-data/public-ipv4", headers=headers)))
        if not address.is_global:
            raise ValueError()
    except (OSError, ValueError):
        sys.exit("DuckDNS: could not verify EC2 identity and public IPv4 through IMDSv2.")
    if sys.argv[1:] == ["--check-ip"]:
        print(address)
        return

    token_path = Path("/etc/online-exam/duckdns.token")
    try:
        info = token_path.lstat()
        if not stat.S_ISREG(info.st_mode) or info.st_uid != 0 or stat.S_IMODE(info.st_mode) != 0o600:
            raise ValueError()
        token = token_path.read_text(encoding="ascii").strip()
        if not re.fullmatch(r"[A-Za-z0-9-]{16,128}", token):
            raise ValueError()
    except (OSError, ValueError):
        sys.exit("DuckDNS: expected a valid token in /etc/online-exam/duckdns.token (root:root, 0600).")
    query = urlencode({"domains": "dut-online-exam", "token": token, "ip": str(address)})
    try:
        if read("https://www.duckdns.org/update?" + query, timeout=12) != "OK":
            sys.exit("DuckDNS: API rejected the update.")
    except (OSError, ValueError):
        # Exceptions can contain the URL, which carries the token.
        sys.exit("DuckDNS: HTTPS update failed.")
    print(f"DuckDNS: accepted IPv4 {address}.")


if __name__ == "__main__":
    main()
