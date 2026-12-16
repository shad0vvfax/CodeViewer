"""Tiny sample file to exercise the viewer's Python support.

Shows imports, module-level constants, a top-level function, a class
with constructor / methods / properties, decorators, type hints, a
nested class, and an async function."""

from __future__ import annotations

import os
from dataclasses import dataclass
from typing import Iterable

GREETING = "hello"
MAX_ITEMS = 100


def greet(name: str) -> str:
    """Return a friendly greeting."""
    return f"{GREETING}, {name}"


class Sample:
    """A trivial container with a label and a bounded counter."""

    def __init__(self, label: str, initial: int = 0) -> None:
        self.label = label
        self.count = initial
        self._items: list[str] = []

    def add(self, item: str) -> int:
        if len(self._items) >= MAX_ITEMS:
            raise RuntimeError("full")
        self._items.append(item)
        self.count += 1
        return self.count

    @property
    def items(self) -> list[str]:
        return list(self._items)

    @staticmethod
    def empty(label: str) -> "Sample":
        return Sample(label)

    class Builder:
        def __init__(self) -> None:
            self.initial = 0

        def with_initial(self, value: int) -> "Sample.Builder":
            self.initial = value
            return self

        def build(self) -> "Sample":
            return Sample("", self.initial)


@dataclass
class Point:
    x: int
    y: int

    def translate(self, dx: int, dy: int) -> "Point":
        return Point(self.x + dx, self.y + dy)


async def fetch(url: str) -> bytes:
    """Pretend to fetch a URL."""
    return b""


if __name__ == "__main__":
    print(greet("world"))
