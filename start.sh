#!/usr/bin/env bash
# ==============================================================================
# Agenda Copilot - Launch Script
# Starts both Spring Boot backend (port 8080) and Vue.js frontend (port 5173)
# ==============================================================================

set -e

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
BACKEND_DIR="$ROOT_DIR/backend"
FRONTEND_DIR="$ROOT_DIR/frontend"

echo "=================================================="
echo "🚀 Starting Agenda Copilot (Local AI Chief of Staff)"
echo "=================================================="

# Check for Ollama connectivity
echo "🔍 Checking local Ollama service on http://localhost:11434..."
if curl -s http://localhost:11434/api/tags > /dev/null 2>&1; then
    echo "✅ Ollama is running."
else
    echo "⚠️ Warning: Ollama does not appear to be running on http://localhost:11434."
    echo "   Ensure Ollama is started ('ollama serve') with a model such as qwen2.5 or llama3.2."
fi

# Cleanup child processes on exit
cleanup() {
    echo ""
    echo "🛑 Shutting down Agenda Copilot services..."
    if [ -n "$BACKEND_PID" ]; then
        kill "$BACKEND_PID" 2>/dev/null || true
    fi
    if [ -n "$FRONTEND_PID" ]; then
        kill "$FRONTEND_PID" 2>/dev/null || true
    fi
    wait 2>/dev/null || true
    echo "👋 Shutdown complete."
    exit 0
}

trap cleanup SIGINT SIGTERM EXIT

# Start Backend
echo ""
echo "📦 Starting Spring Boot Backend on http://localhost:8080..."
cd "$BACKEND_DIR"
if command -v mvn &> /dev/null; then
    mvn spring-boot:run &
elif [ -f "./mvnw" ]; then
    ./mvnw spring-boot:run &
else
    echo "❌ Error: Maven (mvn) or Maven wrapper (mvnw) not found."
    exit 1
fi
BACKEND_PID=$!

# Wait for backend port
echo "⏳ Waiting for Backend to be ready..."
for i in {1..30}; do
    if curl -s http://localhost:8080/api/dashboard > /dev/null 2>&1; then
        echo "✅ Backend is healthy and ready!"
        break
    fi
    sleep 1
done

# Start Frontend
echo ""
echo "🎨 Starting Vue.js Frontend on http://localhost:5173..."
cd "$FRONTEND_DIR"
npm run dev &
FRONTEND_PID=$!

echo ""
echo "=================================================="
echo "🎉 Agenda Copilot is now running!"
echo "   - Dashboard UI: http://localhost:5173"
echo "   - Backend API : http://localhost:8080"
echo "   - SQLite DB   : $BACKEND_DIR/agenda.db"
echo "=================================================="
echo "Press Ctrl+C to stop all services."

# Keep alive
wait $BACKEND_PID $FRONTEND_PID
