"""Объявление `_deskclock._tcp` в локальной сети: по нему телефон находит компьютер."""

from __future__ import annotations

import ipaddress
import logging
import socket

import ifaddr
from zeroconf import ServiceInfo
from zeroconf.asyncio import AsyncZeroconf

log = logging.getLogger("deskclock.bonjour")

SERVICE_TYPE = "_deskclock._tcp.local."


# Виртуальные коммутаторы хоста (WSL, Hyper-V, Docker) и VPN-туннели: телефон до них не достучится.
# «Microsoft Hyper-V Network Adapter» сюда не входит — это обычная сетевая карта Windows в виртуалке.
VIRTUAL_ADAPTERS = ("vethernet", "hyper-v virtual ethernet", "wsl", "virtualbox host-only", "vmware network adapter vmnet", "docker",
                    "tap-windows", "wintun", "wireguard", "zerotier", "tailscale", "loopback")
SHARED_NAT = ipaddress.IPv4Network("100.64.0.0/10")


def _rank(address: ipaddress.IPv4Address) -> int:
    """Домашние роутеры раздают 192.168.x — их первыми: Android берёт первый адрес из Bonjour."""
    if address in ipaddress.IPv4Network("192.168.0.0/16"):
        return 0
    if address in ipaddress.IPv4Network("10.0.0.0/8"):
        return 1
    return 2


def local_addresses() -> list[str]:
    """IPv4 в локальных сетях: без петли, link-local, CGNAT и виртуальных адаптеров."""
    found: set[ipaddress.IPv4Address] = set()
    for adapter in ifaddr.get_adapters():
        label = f"{adapter.name} {adapter.nice_name}".lower()
        if any(word in label for word in VIRTUAL_ADAPTERS):
            continue
        for ip in adapter.ips:
            if not isinstance(ip.ip, str):
                continue
            address = ipaddress.IPv4Address(ip.ip)
            if address.is_private and not (address.is_loopback or address.is_link_local or address in SHARED_NAT):
                found.add(address)
    return [str(a) for a in sorted(found, key=lambda a: (_rank(a), a))]


def _safe_label(name: str) -> str:
    return "".join(ch if ch.isalnum() or ch == "-" else "-" for ch in name).strip("-") or "deskclock"


class Announcer:
    def __init__(self, name: str, port: int, server_id: str) -> None:
        self._name, self._port, self._id = name, port, server_id
        self._zeroconf: AsyncZeroconf | None = None
        self._info: ServiceInfo | None = None

    async def start(self) -> None:
        addresses = local_addresses()
        if not addresses:
            log.warning("нет адреса в локальной сети — Bonjour не объявлен")
            return
        self._info = ServiceInfo(
            SERVICE_TYPE,
            f"{self._name}.{SERVICE_TYPE}",
            addresses=[socket.inet_aton(a) for a in addresses],
            port=self._port,
            properties={"id": self._id, "os": "windows"},
            server=f"{_safe_label(socket.gethostname().split('.')[0])}.local.",
        )
        self._zeroconf = AsyncZeroconf()
        await self._zeroconf.async_register_service(self._info, allow_name_change=True)
        log.info("Bonjour: %s на %s", self._name, ", ".join(addresses))

    async def stop(self) -> None:
        if self._zeroconf is None:
            return
        if self._info is not None:
            await self._zeroconf.async_unregister_service(self._info)
        await self._zeroconf.async_close()
