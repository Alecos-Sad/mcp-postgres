#!/bin/bash
# Start the MCP server with a fresh log file: jdbc-server.log contains only the current session.
cd "$(dirname "$0")" || exit 1
rm -f jdbc-server.log
exec java "$@"