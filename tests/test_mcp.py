"""Talk to the MCP server the way an AI app does: over stdio, against the demo truck."""
import asyncio
import json
import sys
from pathlib import Path

import pytest

mcp = pytest.importorskip("mcp")
from mcp import ClientSession, StdioServerParameters  # noqa: E402
from mcp.client.stdio import stdio_client  # noqa: E402

REPO = Path(__file__).resolve().parent.parent


def _text(res):
    return res.content[0].text if res.content else ""


def _is_error(res):
    return getattr(res, "is_error", getattr(res, "isError", False))


async def _session(tmp_path):
    params = StdioServerParameters(command=sys.executable,
                                   args=["-m", "lc105.mcp_server", "--demo", "--logs", str(tmp_path)],
                                   cwd=str(REPO))
    results = {}
    async with stdio_client(params) as (r, w):
        async with ClientSession(r, w) as s:
            await s.initialize()
            results["tools"] = sorted(t.name for t in (await s.list_tools()).tools)
            results["status"] = json.loads(_text(await s.call_tool("truck_status", {})))
            results["codes"] = json.loads(_text(await s.call_tool("read_fault_codes", {})))
            results["refused"] = json.loads(_text(await s.call_tool("send_read_only_request", {"command": "14FF00"})))
            await s.call_tool("start_drive_log", {})
            await asyncio.sleep(3)
            busy = await s.call_tool("read_fault_codes", {})
            results["busy_is_error"] = _is_error(busy)
            results["stopped"] = json.loads(_text(await s.call_tool("stop_drive_log", {})))
            bad = await s.call_tool("summarize_drive_log", {"file_name": "../../secret.csv"})
            results["traversal_is_error"] = _is_error(bad)
    return results


def test_mcp_server_end_to_end(tmp_path):
    res = asyncio.run(_session(tmp_path))
    assert "clear" not in " ".join(res["tools"])
    assert {"truck_status", "read_fault_codes", "live_readings", "start_drive_log"} <= set(res["tools"])
    assert res["status"]["source"] == "demo truck"
    assert [c["code"] for c in res["codes"]["codes"]] == ["P0110", "P0500"]
    assert res["refused"]["refused"] is True
    assert res["busy_is_error"] is True
    assert res["stopped"]["stopped"] is True and res["stopped"]["summary"]["rows"] > 0
    assert res["traversal_is_error"] is True
    assert list(tmp_path.glob("drive_*.csv"))
