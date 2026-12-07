# Letting an AI app read the truck (MCP)

`lc105.mcp_server` is an MCP server: a standard way for AI apps to call tools. Claude Desktop,
Claude Code and other MCP-capable apps can use it to read the truck themselves.

## Tools

| Tool | What it does | Changes anything? |
|---|---|---|
| `truck_status` | Connects; adapter, battery, readings available, log status | No |
| `read_fault_codes` | Codes with meanings for this engine, check engine light, freeze frame | No |
| `live_readings` | One snapshot of every reading (from the running log, if one is on) | No |
| `start_drive_log` | Starts a CSV log in the background | Writes a file in `logs/` |
| `stop_drive_log` | Stops it and returns the summary | Writes a file in `logs/` |
| `list_drive_logs` | Saved logs, newest first | No |
| `summarize_drive_log` | Warm-up, idle, charging, fuel estimate, P0110/P0500 checks | No |
| `send_read_only_request` | One allow-listed read request, e.g. `010C` | No |

There is deliberately **no tool to clear codes or control anything**. Clearing stays a CLI command
you run yourself (`python -m lc105 clear --yes`). Controls come with the ESP32 box, behind a
confirm-on-phone step.

While a log runs it holds the adapter: `live_readings` answers from the log and the other
adapter tools ask you to stop the log first.

## Install once

In the repo folder, with the venv active:
```
pip install -e .
```
This makes `lc105` importable from anywhere, which the apps below need.

## Claude Desktop (Windows)

Settings → Developer → Edit Config opens `%APPDATA%\Claude\claude_desktop_config.json`. Add
(change the paths and COM port to yours):
```json
{
  "mcpServers": {
    "land-cruiser": {
      "command": "C:\\Users\\Karl\\lc105-scanner\\.venv\\Scripts\\python.exe",
      "args": ["-m", "lc105.mcp_server", "--port", "COM5",
               "--logs", "C:\\Users\\Karl\\lc105-scanner\\logs"]
    }
  }
}
```
Restart Claude Desktop. Use `"--demo"` instead of `"--port", "COM5"` to try it without the truck.
Then ask: "Check the truck and read the codes."

## Claude Code

The repo's `.mcp.json` registers the server. Start Claude Code from a terminal with the venv
active and `LC105_PORT` set (`setx LC105_PORT COM5`, or `set LC105_DEMO=1` for the demo).
Claude Code asks you to approve the server the first time.

## Other apps

Any app that can launch a stdio MCP server can use the same command:
`<venv python> -m lc105.mcp_server --port COM5`.

## Check it works without an app

```
python -m lc105.mcp_server --demo
```
It waits silently for an app on stdin/stdout; Ctrl+C to quit. `python -m pytest -q` includes a
test that talks to it like an app does.
