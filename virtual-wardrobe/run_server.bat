@echo off
rem Virtual try-on server: fully offline (no internet needed after download_weights.py).
cd /d %~dp0
set HF_HOME=%~dp0weights\hf_home
set HF_HUB_OFFLINE=1
set TRANSFORMERS_OFFLINE=1
.venv\Scripts\python.exe app\server.py %*
