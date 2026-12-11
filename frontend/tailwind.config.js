/** @type {import('tailwindcss').Config} */
export default {
  content: ["./index.html", "./src/**/*.{js,ts,jsx,tsx}"],
  theme: {
    extend: {
      colors: {
        ink: {
          950: "#0B0F14",
          900: "#101720",
          800: "#182230",
          700: "#243040",
          600: "#38495C",
        },
        signal: {
          400: "#F2B84B", // warm amber — the platform's "go" signal, distinct from generic terracotta
          500: "#E3A22E",
          600: "#C2841D",
        },
        mist: {
          300: "#AEB9C6",
          200: "#CBD3DC",
          100: "#E7EBEF",
        },
        green: { 500: "#3FB673" },
        yellow: { 500: "#E3A22E" },
        red: { 500: "#E0604F" },
      },
      fontFamily: {
        display: ["'Space Grotesk'", "system-ui", "sans-serif"],
        body: ["'Inter'", "system-ui", "sans-serif"],
        mono: ["'JetBrains Mono'", "monospace"],
      },
    },
  },
  plugins: [],
};
