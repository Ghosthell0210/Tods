"""Suite de pruebas backend y de contrato Android <-> rtcvpn_server.py / xproto.py.

Ejecutar con dependencias reales del servidor:
    pip install -r public/assets/aistudio/requirements_ab49c9ab.txt
    python3 -m unittest -v tests/test_backend_protocol.py

Las pruebas que requieren `aiortc` o `requests` NO sustituyen esas librerías
con mocks: se omiten explícitamente cuando faltan en el entorno actual.
"""

from __future__ import annotations

import asyncio
import hashlib
import importlib.util
import re
import socket
import struct
import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SERVER_FILE = ROOT / "public" / "assets" / "aistudio" / "rtcvpn_server_4d09dc48.py"
XPROTO_FILE = ROOT / "public" / "assets" / "aistudio" / "xproto_364e6a29.py"
ANDROID_JAVA = ROOT / "app" / "src" / "main" / "java" / "com" / "todusvpn" / "client"

HAS_REQUESTS = importlib.util.find_spec("requests") is not None
HAS_AIORTC = importlib.util.find_spec("aiortc") is not None

SYNTH_CLIENT_PHONE = "5300000001"
SYNTH_SERVER_PHONE = "5300000002"
SYNTH_SECRET = "x" * 32
SYNTH_JWT = "eyJhbGciOiJub25lIn0.eyJzdWIiOiJ0ZXN0In0.synth_sig_value"


def _load_real_module(name: str, file_path: Path):
    spec = importlib.util.spec_from_file_location(name, str(file_path))
    if spec is None or spec.loader is None:
        raise RuntimeError(f"No se pudo cargar spec para {file_path}")
    mod = importlib.util.module_from_spec(spec)
    sys.modules[name] = mod
    spec.loader.exec_module(mod)
    return mod


def _load_server_pair():
    """Carga los módulos reales `xproto` y `rtcvpn_server` sin mocks."""
    xproto = _load_real_module("xproto", XPROTO_FILE)
    server = _load_real_module("rtcvpn_server", SERVER_FILE)
    return xproto, server


class _LoopbackDataChannel:
    """Canal binario mínimo para probar RtcVpnServer._handle_frame/_open_stream/_pump."""

    def __init__(self, label: str = "todus-vpn", channel_id: int = 1):
        self.label = label
        self.id = channel_id
        self.readyState = "open"
        self.sent: list[bytes] = []
        self._handlers: dict[str, list] = {}

    def on(self, event: str):
        def decorator(fn):
            self._handlers.setdefault(event, []).append(fn)
            return fn
        return decorator

    def send(self, data: bytes):
        self.sent.append(bytes(data))

    def close(self):
        self.readyState = "closed"
        for fn in list(self._handlers.get("close", [])):
            fn()

    def decode_sent(self) -> list[tuple[int, int, bytes]]:
        frames: list[tuple[int, int, bytes]] = []
        for pkt in self.sent:
            i, n = 0, len(pkt)
            while i + 7 <= n:
                typ, sid, ln = struct.unpack(">BIH", pkt[i:i + 7])
                if i + 7 + ln > n:
                    raise AssertionError(f"Frame truncado emitido: typ={typ} sid={sid} len={ln}")
                frames.append((typ, sid, pkt[i + 7:i + 7 + ln]))
                i += 7 + ln
            if i != n:
                raise AssertionError(f"Bytes sobrantes emitidos: {n - i}")
        return frames


class TestAndroidBackendContract(unittest.TestCase):
    """Pruebas estáticas reales de contrato entre Kotlin y Python (sin mocks)."""

    @classmethod
    def setUpClass(cls):
        cls.server_src = SERVER_FILE.read_text(encoding="utf-8")
        cls.xproto_src = XPROTO_FILE.read_text(encoding="utf-8")
        cls.frame_kt = (ANDROID_JAVA / "protocol" / "FrameCodec.kt").read_text(encoding="utf-8")
        cls.auth_kt = (ANDROID_JAVA / "protocol" / "TodusAuth.kt").read_text(encoding="utf-8")
        cls.xmpp_kt = (ANDROID_JAVA / "protocol" / "TodusXmpp.kt").read_text(encoding="utf-8")
        cls.socks_kt = (ANDROID_JAVA / "vpn" / "LocalSocks5Server.kt").read_text(encoding="utf-8")
        cls.engine_kt = (ANDROID_JAVA / "vpn" / "RtcVpnEngine.kt").read_text(encoding="utf-8")
        cls.service_kt = (ANDROID_JAVA / "vpn" / "RtcVpnService.kt").read_text(encoding="utf-8")
        cls.gradle_kts = (ROOT / "app" / "build.gradle.kts").read_text(encoding="utf-8")

    def test_frame_header_and_types_match(self):
        self.assertIn('struct.pack(">BIH"', self.server_src)
        self.assertIn("HEADER_SIZE = 7", self.frame_kt)
        self.assertIn("MAX_CHUNK = 16384", self.server_src)
        self.assertIn("MAX_CHUNK = 16384", self.frame_kt)
        self.assertIn("MAX_PAYLOAD = 65535", self.frame_kt)
        for const, val in [
            ("TYPE_OPEN", 0),
            ("TYPE_DATA", 1),
            ("TYPE_CLOSE", 2),
            ("TYPE_OPEN_ERROR", 3),
            ("TYPE_OPEN_OK", 4),
            ("TYPE_PING", 5),
            ("TYPE_PONG", 6),
        ]:
            self.assertIn(f"const val {const}: Byte = {val}", self.frame_kt)

    def test_auth_endpoint_user_agent_and_jwt_regex_match(self):
        self.assertIn("https://auth.todus.cu/v2/auth/token", self.xproto_src)
        self.assertIn("https://auth.todus.cu/v2/auth/token", self.auth_kt)
        self.assertIn("ToDus 2.1.1", self.xproto_src)
        self.assertIn("ToDus 2.1.1", self.auth_kt)
        # Misma expresión regular JWT en auth, xproto y enmascarado de logs
        py_pat = r"eyJ[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+"
        self.assertIn(py_pat, self.xproto_src)
        kt_pat = r"eyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+"
        self.assertIn(kt_pat, self.auth_kt)
        self.assertIn(kt_pat, self.service_kt)

    def test_xmpp_host_port_and_signaling_verbs_match(self):
        self.assertIn('HOST, PORT = "im.todus.cu", 1756', self.xproto_src)
        self.assertIn('host: String = "im.todus.cu"', self.xmpp_kt)
        self.assertIn("port: Int = 1756", self.xmpp_kt)
        for verb in ("CALL:", "ACCEPT:", "OFFER:", "ANSWER:", "READY"):
            self.assertIn(verb, self.server_src)
            self.assertIn(verb, self.engine_kt)
        self.assertIn('"todus-vpn"', self.server_src)
        self.assertIn('"todus-vpn"', self.engine_kt)

    def test_minsdk_and_abi_split_configuration(self):
        self.assertRegex(self.gradle_kts, r"minSdk\s*=\s*29")
        self.assertIn('include("arm64-v8a", "armeabi-v7a")', self.gradle_kts)
        self.assertIn("isUniversalApk = false", self.gradle_kts)
        self.assertIn("useLegacyPackaging = true", self.gradle_kts)
        self.assertIn("isMinifyEnabled = true", self.gradle_kts)
        self.assertIn("isShrinkResources = true", self.gradle_kts)
        self.assertIn('signingConfig = signingConfigs.getByName("release")', self.gradle_kts)
        self.assertIn("Firma Release obligatoria", self.gradle_kts)
        self.assertNotIn('signingConfig = signingConfigs.getByName("debug")', self.gradle_kts)

    def test_socks5_rejects_non_tcp_and_validates_target(self):
        self.assertIn("reqVer != 0x05 || cmd != 0x01", self.socks_kt)
        self.assertIn("host.isBlank() || targetPort !in 1..65535", self.socks_kt)

    def test_webrtc_engine_guards_against_race_and_observer_deadlock(self):
        self.assertIn("failAsync(", self.engine_kt)
        self.assertIn("answerApplied.compareAndSet(false, true)", self.engine_kt)
        self.assertIn("offerSent.compareAndSet(false, true)", self.engine_kt)
        self.assertIn("webrtcInitialized.compareAndSet(false, true)", self.engine_kt)
        self.assertIn("synchronized(sendLock)", self.engine_kt)


class TestFrameWireFormatAndSecurityMasking(unittest.TestCase):
    """Pruebas reales sobre codificación binaria >BIH y enmascarado JWT."""

    @staticmethod
    def encode(typ: int, sid: int, payload: bytes = b"") -> bytes:
        ln = min(len(payload), 65535)
        return struct.pack(">BIH", typ, sid & 0xFFFFFFFF, ln) + payload[:ln]

    @staticmethod
    def decode_all(buf: bytes) -> list[tuple[int, int, bytes]]:
        out = []
        i, n = 0, len(buf)
        while i + 7 <= n:
            typ, sid, ln = struct.unpack(">BIH", buf[i:i + 7])
            if i + 7 + ln > n:
                break
            out.append((typ, sid, buf[i + 7:i + 7 + ln]))
            i += 7 + ln
        return out

    def test_roundtrip_all_frame_types_and_boundaries(self):
        cases = [
            (0, 1, b"example.com:443"),
            (1, 0xFFFFFFFF, b"A" * 16384),
            (1, 7, b"B" * 65535),
            (2, 42, b""),
            (3, 9, b"\x04timeout"),
            (4, 9, b""),
            (5, 0, b""),
            (6, 0, b""),
        ]
        for typ, sid, payload in cases:
            raw = self.encode(typ, sid, payload)
            decoded = self.decode_all(raw)
            self.assertEqual(decoded, [(typ, sid, payload)])

    def test_coalesced_and_truncated_frames(self):
        f1 = self.encode(4, 1, b"")
        f2 = self.encode(1, 1, b"hola")
        partial = self.encode(1, 1, b"mundo")[:-2]
        decoded = self.decode_all(f1 + f2 + partial)
        self.assertEqual(decoded, [(4, 1, b""), (1, 1, b"hola")])

    def test_jwt_masking_redacts_tokens_without_touching_normal_logs(self):
        regex = re.compile(r"eyJ[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+")
        sample = f"[auth] ok token={SYNTH_JWT} status=200\n[vpn] interfaz tun0 activa"
        masked = regex.sub("[JWT_OCULTO]", sample)
        self.assertNotIn(SYNTH_JWT, masked)
        self.assertIn("[JWT_OCULTO]", masked)
        self.assertIn("[vpn] interfaz tun0 activa", masked)


class TestRealTcpEchoBackendLoopback(unittest.TestCase):
    """Verifica el servidor TCP echo local usado por pruebas de proxy."""

    def test_loopback_echo_ipv4(self):
        async def run():
            async def handle(reader, writer):
                try:
                    data = await reader.read(1024)
                    writer.write(b"ECHO:" + data)
                    await writer.drain()
                finally:
                    writer.close()

            srv = await asyncio.start_server(handle, "127.0.0.1", 0)
            port = srv.sockets[0].getsockname()[1]
            async with srv:
                r, w = await asyncio.open_connection("127.0.0.1", port)
                w.write(b"ping123")
                await w.drain()
                resp = await asyncio.wait_for(r.read(1024), timeout=3)
                w.close()
                self.assertEqual(resp, b"ECHO:ping123")

        asyncio.run(run())


@unittest.skipUnless(HAS_REQUESTS, "Falta dependencia real 'requests' (instala requirements_ab49c9ab.txt)")
class TestRealXprotoModule(unittest.TestCase):
    """Pruebas directas contra xproto_364e6a29.py real (requiere 'requests')."""

    @classmethod
    def setUpClass(cls):
        cls.xproto = _load_real_module("xproto_real_test", XPROTO_FILE)

    def test_pb_field_encoding_small_and_multibyte_varint(self):
        small = self.xproto.pb_field(1, b"abc")
        self.assertEqual(small, bytes([(1 << 3) | 2, 3]) + b"abc")

        b128 = b"Z" * 128
        big = self.xproto.pb_field(2, b128)
        self.assertEqual(big[:3], bytes([(2 << 3) | 2, 0x80, 0x01]))
        self.assertEqual(big[3:], b128)

        b300 = b"Q" * 300
        huge = self.xproto.pb_field(2, b300)
        self.assertEqual(huge[:3], bytes([(2 << 3) | 2, 0xAC, 0x02]))
        self.assertEqual(huge[3:], b300)

    def test_xml_escape_unescape_roundtrip_without_double_decode(self):
        raw = """<m o='a&b' d="x&lt;y">hola</m>"""
        esc = self.xproto.xml_escape(raw)
        self.assertNotIn("<m", esc)
        self.assertEqual(self.xproto.xml_unescape(esc), raw)

    def test_xmpp_drain_handles_fragmented_and_coalesced_stanzas(self):
        received = []
        x = self.xproto.TodusXmpp(SYNTH_CLIENT_PHONE, SYNTH_JWT, res_suffix="_Android", log=lambda *_: None)
        x.on_message = lambda body, frm, xml: received.append((body, frm))

        part1 = f"<presence f='a'/><m f='{SYNTH_SERVER_PHONE}@im.todus.cu/s' o='{SYNTH_CLIENT_PHONE}@im.todus.cu/c'>"
        part2 = "<b>CALL:5300000001</b></m><m f='srv'><b>ANSWER:v=0&amp;test</b></m>"
        x.buf = part1
        x._drain()
        self.assertEqual(received, [])
        x.buf += part2
        x._drain()
        self.assertEqual(
            received,
            [
                ("CALL:5300000001", f"{SYNTH_SERVER_PHONE}@im.todus.cu/s"),
                ("ANSWER:v=0&test", "srv"),
            ],
        )

    def test_xmpp_resource_matches_md5_plus_suffix(self):
        x = self.xproto.TodusXmpp(SYNTH_SERVER_PHONE, SYNTH_JWT, res_suffix="_Server", log=lambda *_: None)
        expected = hashlib.md5(SYNTH_SERVER_PHONE.encode()).hexdigest() + "_Server"
        self.assertEqual(x.res, expected)
        self.assertEqual(x.full_jid, f"{SYNTH_SERVER_PHONE}@im.todus.cu/{expected}")


@unittest.skipUnless(HAS_REQUESTS and HAS_AIORTC, "Faltan dependencias reales 'aiortc'/'requests' (instala requirements_ab49c9ab.txt)")
class TestRealRtcVpnServer(unittest.TestCase):
    """Pruebas directas contra RtcVpnServer real (requiere 'aiortc' y 'requests')."""

    @classmethod
    def setUpClass(cls):
        cls.xproto, cls.server_mod = _load_server_pair()

    def test_ping_returns_empty_pong(self):
        srv = self.server_mod.RtcVpnServer(SYNTH_SERVER_PHONE)
        dc = _LoopbackDataChannel()
        srv._on_datachannel(dc)
        srv._on_dc_message(struct.pack(">BIH", 5, 0, 0))
        self.assertEqual(dc.decode_sent(), [(6, 0, b"")])

    def test_open_data_close_roundtrip_against_local_tcp_echo(self):
        srv = self.server_mod.RtcVpnServer(SYNTH_SERVER_PHONE)
        dc = _LoopbackDataChannel()
        srv._on_datachannel(dc)

        async def scenario():
            srv.loop = asyncio.get_running_loop()

            async def echo(reader, writer):
                try:
                    data = await reader.read(4096)
                    writer.write(b"OK:" + data)
                    await writer.drain()
                finally:
                    writer.close()

            tcp = await asyncio.start_server(echo, "127.0.0.1", 0)
            port = tcp.sockets[0].getsockname()[1]
            async with tcp:
                target = f"127.0.0.1:{port}".encode()
                await srv._open_stream(10, target.decode())
                srv._handle_frame(1, 10, b"hello-vpn")
                # Dar tiempo al pump para leer y enviar DATA + CLOSE
                await asyncio.sleep(0.15)
                srv._handle_frame(2, 10, b"")
                await asyncio.sleep(0.05)

        asyncio.run(scenario())
        frames = dc.decode_sent()
        self.assertEqual(frames[0], (4, 10, b""))  # OPEN_OK
        data_payload = b"".join(p for t, s, p in frames if t == 1 and s == 10)
        self.assertEqual(data_payload, b"OK:hello-vpn")

    def test_open_invalid_port_and_refused_port_return_open_error(self):
        srv = self.server_mod.RtcVpnServer(SYNTH_SERVER_PHONE)
        dc = _LoopbackDataChannel()
        srv._on_datachannel(dc)

        # Buscar un puerto cerrado local
        s = socket.socket()
        s.bind(("127.0.0.1", 0))
        closed_port = s.getsockname()[1]
        s.close()

        async def scenario():
            srv.loop = asyncio.get_running_loop()
            await srv._open_stream(1, "127.0.0.1:0")
            await srv._open_stream(2, "127.0.0.1:65536")
            await srv._open_stream(3, f"127.0.0.1:{closed_port}")

        asyncio.run(scenario())
        frames = dc.decode_sent()
        self.assertEqual(len(frames), 3)
        for idx, (typ, sid, payload) in enumerate(frames, start=1):
            self.assertEqual(typ, 3)  # OPEN_ERROR
            self.assertEqual(sid, idx)
            self.assertGreaterEqual(len(payload), 2)
            self.assertEqual(payload[0], 1)

    def test_open_duplicate_sid_does_not_kill_new_stream_regression(self):
        """Detecta la regresión en _pump (finally) cuando se reutiliza un sid."""
        srv = self.server_mod.RtcVpnServer(SYNTH_SERVER_PHONE)
        dc = _LoopbackDataChannel()
        srv._on_datachannel(dc)

        async def scenario():
            srv.loop = asyncio.get_running_loop()

            async def slow_server(reader, writer):
                await asyncio.sleep(0.5)
                writer.close()

            tcp = await asyncio.start_server(slow_server, "127.0.0.1", 0)
            port = tcp.sockets[0].getsockname()[1]
            async with tcp:
                await srv._open_stream(99, f"127.0.0.1:{port}")
                first_writer = srv.streams[99][1]
                await srv._open_stream(99, f"127.0.0.1:{port}")
                second_writer = srv.streams[99][1]
                await asyncio.sleep(0.1)
                self.assertIsNot(first_writer, second_writer)
                self.assertIn(99, srv.streams, "El _pump del stream anterior borró el sid nuevo")
                srv._close_stream(99)

        asyncio.run(scenario())


if __name__ == "__main__":
    unittest.main()
