# Playwright's official image ships Chromium/Firefox/WebKit + all OS dependencies pre-installed,
# so there's no separate "playwright install" step needed at container build/run time.
FROM mcr.microsoft.com/playwright:v1.64.1-jammy

WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci
COPY . .
RUN npm run build

EXPOSE 3100
CMD ["node", "dist/server.js"]
