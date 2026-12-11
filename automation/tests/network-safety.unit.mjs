import test from "node:test";
import assert from "node:assert/strict";
import { isPrivateIpv4, isPrivateIpv6 } from "../dist/networkSafety.js";

test("blocks private, link-local, shared and reserved IPv4 ranges", () => {
  for (const address of [
    "0.0.0.0", "10.0.0.1", "100.64.0.1", "127.0.0.1", "169.254.169.254",
    "172.16.0.1", "192.168.1.1", "192.0.2.10", "198.18.0.1", "198.51.100.10",
    "203.0.113.10", "224.0.0.1", "240.0.0.1",
  ]) assert.equal(isPrivateIpv4(address), true, `${address} must be blocked`);
  for (const address of ["1.1.1.1", "8.8.8.8", "142.250.72.14"]) {
    assert.equal(isPrivateIpv4(address), false, `${address} should remain public`);
  }
});

test("blocks non-global and IPv4-mapped private IPv6 ranges", () => {
  for (const address of [
    "::", "::1", "fe80::1", "fc00::1", "fd00::1", "ff02::1",
    "::ffff:127.0.0.1", "::ffff:7f00:1", "2001:db8::1", "2002:7f00:1::1",
  ]) assert.equal(isPrivateIpv6(address), true, `${address} must be blocked`);
  assert.equal(isPrivateIpv6("2606:4700:4700::1111"), false);
});

test("rejects local and IPv4-mapped loopback application URLs before navigation", async () => {
  const { assertSafeApplicationUrl } = await import("../dist/networkSafety.js");
  await assert.rejects(assertSafeApplicationUrl("http://127.0.0.1:8080/apply"), /prohibited local or private host/);
  await assert.rejects(assertSafeApplicationUrl("http://localhost/apply"), /prohibited local or private host/);
  await assert.rejects(assertSafeApplicationUrl("http://[::ffff:7f00:1]/apply"), /prohibited local or private host/);
  await assert.rejects(assertSafeApplicationUrl("file:///etc/passwd"), /HTTP\(S\) URL/);
});
