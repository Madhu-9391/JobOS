import { useState } from "react";
import { Menu, X } from "lucide-react";
import { NavLink, Outlet } from "react-router-dom";
import { useAuth } from "../hooks/useAuth";
import { useAuthStore } from "../store/authStore";
import { NotificationBell } from "./NotificationBell";

const primaryLinks = [
  { to: "/dashboard", label: "Dashboard" },
  { to: "/jobs", label: "Jobs" },
  { to: "/discovery", label: "Discovery" },
  { to: "/applications", label: "Applications" },
  { to: "/contacts", label: "Contacts" },
  { to: "/resume", label: "Resume" },
  { to: "/beast-mode", label: "Beast Mode" },
  { to: "/career-os", label: "Career OS" },
  { to: "/coach", label: "Coach" },
  { to: "/settings", label: "Settings" },
];

export function AppShell() {
  const [menuOpen, setMenuOpen] = useState(false);
  const { logout } = useAuth();
  const user = useAuthStore((state) => state.user);

  const links = user?.role === "ADMIN"
    ? [...primaryLinks, { to: "/admin", label: "Admin" }]
    : primaryLinks;

  return (
    <div className="min-h-screen bg-ink-950 text-mist-100">
      <a
        href="#main-content"
        className="sr-only focus:not-sr-only focus:absolute focus:left-4 focus:top-3 focus:z-50 focus:rounded-md focus:bg-signal-400 focus:px-3 focus:py-2 focus:text-ink-950"
      >
        Skip to main content
      </a>
      <header className="sticky top-0 z-40 border-b border-ink-700 bg-ink-950/95 backdrop-blur">
        <div className="mx-auto flex h-16 max-w-[1440px] items-center justify-between px-4 sm:px-6">
          <NavLink to="/dashboard" className="font-mono text-xs tracking-[0.2em] text-signal-400">
            JobOS
          </NavLink>

          <nav className="hidden items-center gap-1 lg:flex" aria-label="Primary navigation">
            {links.map((link) => (
              <NavLink
                key={link.to}
                to={link.to}
                className={({ isActive }) =>
                  `rounded-md px-2.5 py-2 text-sm transition-colors ${
                    isActive
                      ? "bg-ink-800 text-mist-100"
                      : "text-mist-300 hover:bg-ink-900 hover:text-mist-100"
                  }`
                }
              >
                {link.label}
              </NavLink>
            ))}
          </nav>

          <div className="flex items-center gap-2">
            <NotificationBell />
            <button
              type="button"
              onClick={() => logout()}
              className="hidden rounded-md px-2.5 py-2 text-sm text-mist-300 hover:bg-ink-900 hover:text-mist-100 sm:block"
            >
              Sign out
            </button>
            <button
              type="button"
              className="rounded-md p-2 text-mist-300 hover:bg-ink-900 hover:text-mist-100 lg:hidden"
              aria-label={menuOpen ? "Close navigation" : "Open navigation"}
              aria-expanded={menuOpen}
              onClick={() => setMenuOpen((open) => !open)}
            >
              {menuOpen ? <X size={20} /> : <Menu size={20} />}
            </button>
          </div>
        </div>

        {menuOpen && (
          <nav className="border-t border-ink-700 px-4 py-3 lg:hidden" aria-label="Mobile navigation">
            <div className="grid grid-cols-2 gap-1 sm:grid-cols-3">
              {links.map((link) => (
                <NavLink
                  key={link.to}
                  to={link.to}
                  onClick={() => setMenuOpen(false)}
                  className={({ isActive }) =>
                    `rounded-md px-3 py-2 text-sm ${
                      isActive ? "bg-ink-800 text-mist-100" : "text-mist-300 hover:bg-ink-900"
                    }`
                  }
                >
                  {link.label}
                </NavLink>
              ))}
              <button
                type="button"
                onClick={() => logout()}
                className="rounded-md px-3 py-2 text-left text-sm text-mist-300 hover:bg-ink-900 sm:hidden"
              >
                Sign out
              </button>
            </div>
          </nav>
        )}
      </header>
      <div id="main-content" tabIndex={-1}>
        <Outlet />
      </div>
    </div>
  );
}
