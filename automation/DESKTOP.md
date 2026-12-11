# One-click local Chrome connection (Windows development setup)

Open JobOS on http://127.0.0.1:5173 or http://localhost:5173. Click Auto-fill application, or Settings > Connect browser. Beast Mode automatically connects on Run now if auto-submission is enabled. The local helper runs on loopback port 31731 and starts the agent without a terminal or manual credentials.

The first connection requires Chrome Remote Debugging to be enabled at chrome://inspect/#remote-debugging and browser-owner approval if prompted. The Settings page can open the permission page. No browser credentials are copied. JobOS never silently opens a different profile.

If the helper is not running, open Connect JobOS Browser on the desktop. Its Windows Startup shortcut starts it on sign-in. The helper stores no pairing token on disk. An unused offline pairing is replaced on explicit connection. If a previously used device is offline after restart, check unfinished applications and disconnect it before reconnecting. For production or other hosts, use a separately provisioned trusted local connector; the development helper accepts only the two exact local JobOS origins.