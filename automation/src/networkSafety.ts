import { lookup } from "node:dns/promises";
import { isIP } from "node:net";
import { isControlledFixtureUrl } from "./controlledFixture.js";

function inRange(value: number, start: number, end: number): boolean {
  return value >= start && value <= end;
}

/** Reject non-public IPv4 and special-purpose ranges before Chromium can navigate to them. */
export function isPrivateIpv4(address: string): boolean {
  const octets = address.split(".").map(Number);
  if (octets.length !== 4 || octets.some(n => !Number.isInteger(n) || n < 0 || n > 255)) return true;
  const [a, b, c] = octets;
  if (a === 0 || a === 10 || a === 127 || a >= 224) return true;
  if (a === 169 && b === 254) return true;
  if (a === 172 && inRange(b, 16, 31)) return true;
  if (a === 192 && b === 168) return true;
  if (a === 100 && inRange(b, 64, 127)) return true; // Shared address space (RFC 6598).
  if (a === 198 && (b === 18 || b === 19)) return true; // Benchmarking.
  if (a === 192 && b === 0 && c === 0) return true; // IETF protocol assignments.
  if (a === 192 && b === 0 && c === 2) return true; // Documentation.
  if (a === 192 && b === 88 && c === 99) return true; // Deprecated 6to4 relay anycast.
  if (a === 198 && b === 51 && c === 100) return true; // Documentation.
  if (a === 203 && b === 0 && c === 113) return true; // Documentation.
  return false;
}

function mappedIpv4FromIpv6(address: string): string | null {
  const value = address.toLowerCase();
  const dotted = value.match(/^::ffff:(\d{1,3}(?:\.\d{1,3}){3})$/);
  if (dotted) return dotted[1];
  const hex = value.match(/^::ffff:([0-9a-f]{1,4}):([0-9a-f]{1,4})$/);
  if (!hex) return null;
  const high = Number.parseInt(hex[1], 16);
  const low = Number.parseInt(hex[2], 16);
  return `${high >> 8}.${high & 255}.${low >> 8}.${low & 255}`;
}

/** Conservatively permit only global-unicast IPv6; reject mapped private IPv4 and special ranges. */
export function isPrivateIpv6(address: string): boolean {
  const value = address.toLowerCase();
  const mapped = mappedIpv4FromIpv6(value);
  if (mapped) return isPrivateIpv4(mapped);

  const firstGroup = Number.parseInt(value.split(":")[0] || "0", 16);
  // Global unicast is 2000::/3. This rejects unspecified, loopback, link-local,
  // ULA, multicast, IPv4-compatible, NAT64 and other non-global address spaces.
  if (!inRange(firstGroup, 0x2000, 0x3fff)) return true;
  if (value.startsWith("2001:db8:")) return true; // Documentation.
  if (value.startsWith("2001:0000:")) return true; // Teredo.
  if (value.startsWith("2001:0002:")) return true; // Benchmarking.
  if (value.startsWith("2001:0010:")) return true; // ORCHID.
  if (value.startsWith("2002:")) return true; // 6to4 embeds an IPv4 destination.
  return false;
}

/** Validate both the requested URL and every browser subresource/redirect destination. */
export async function assertSafeApplicationUrl(raw: string): Promise<void> {
  let url: URL;
  try {
    url = new URL(raw);
  } catch {
    throw new Error("Application URL is invalid.");
  }
  if (!["https:", "http:"].includes(url.protocol) || url.username || url.password) {
    throw new Error("Application URL must be an HTTP(S) URL without embedded credentials.");
  }
  if (isControlledFixtureUrl(raw)) return;
  const host = url.hostname.toLowerCase().replace(/^\[|\]$/g, "");
  if (!host || host === "localhost" || host.endsWith(".localhost") || host.endsWith(".local") ||
      host === "metadata.google.internal") {
    throw new Error("Application URL targets a prohibited local or private host.");
  }
  if (isIP(host) === 4 && isPrivateIpv4(host)) {
    throw new Error("Application URL targets a prohibited local or private host.");
  }
  if (isIP(host) === 6 && isPrivateIpv6(host)) {
    throw new Error("Application URL targets a prohibited local or private host.");
  }

  let records: Array<{ address: string; family: number }>;
  try {
    records = await lookup(host, { all: true, verbatim: true });
  } catch {
    throw new Error("Application host could not be resolved. Check the URL and retry.");
  }
  if (!records.length || records.some(record => record.family === 4
      ? isPrivateIpv4(record.address)
      : record.family === 6 && isPrivateIpv6(record.address))) {
    throw new Error("Application URL resolves to a prohibited network address.");
  }
}
