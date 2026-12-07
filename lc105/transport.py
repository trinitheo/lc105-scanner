"""Ways to reach the ELM327: Bluetooth/USB serial port, Wi-Fi (TCP), or the demo truck."""
from __future__ import annotations

import socket
import time


class Transport:
    def write(self, data: bytes) -> None:
        raise NotImplementedError

    def read_until_prompt(self, timeout: float) -> str:
        raise NotImplementedError

    def close(self) -> None:
        pass


class SerialTransport(Transport):
    """A Bluetooth ELM327 paired in Windows shows up as a COM port (e.g. COM5).

    The baud rate does not matter for Bluetooth; it matters for USB cables (usually 38400).
    """

    def __init__(self, port: str, baud: int = 38400):
        import serial  # pyserial

        self.ser = serial.Serial(port, baud, timeout=0.1, write_timeout=2)

    def write(self, data: bytes) -> None:
        self.ser.reset_input_buffer()
        self.ser.write(data)
        self.ser.flush()

    def read_until_prompt(self, timeout: float) -> str:
        buf = bytearray()
        end = time.monotonic() + timeout
        while time.monotonic() < end:
            chunk = self.ser.read(256)
            if chunk:
                buf += chunk
                if b">" in chunk:
                    break
        return buf.decode("ascii", "replace")

    def close(self) -> None:
        self.ser.close()


class TcpTransport(Transport):
    """Wi-Fi ELM327 adapters, usually 192.168.0.10:35000."""

    def __init__(self, host: str, port: int):
        self.sock = socket.create_connection((host, port), timeout=5)
        self.sock.settimeout(0.1)

    def write(self, data: bytes) -> None:
        self.sock.settimeout(0.0)
        try:
            while self.sock.recv(4096):
                pass
        except (BlockingIOError, OSError):
            pass
        self.sock.settimeout(0.1)
        self.sock.sendall(data)

    def read_until_prompt(self, timeout: float) -> str:
        buf = bytearray()
        end = time.monotonic() + timeout
        while time.monotonic() < end:
            try:
                chunk = self.sock.recv(256)
            except socket.timeout:
                continue
            if not chunk:
                break
            buf += chunk
            if b">" in chunk:
                break
        return buf.decode("ascii", "replace")

    def close(self) -> None:
        self.sock.close()


def find_elm_ports(baud: int = 38400) -> list[tuple[str, str, bool]]:
    """List serial ports and say which one answers like an ELM327: [(port, description, is_elm)]."""
    from serial.tools import list_ports

    found = []
    for p in list_ports.comports():
        is_elm = False
        try:
            t = SerialTransport(p.device, baud)
            try:
                t.write(b"ATI\r")
                is_elm = "ELM" in t.read_until_prompt(4.0).upper()
            finally:
                t.close()
        except Exception:
            pass
        found.append((p.device, p.description or "", is_elm))
    return found
