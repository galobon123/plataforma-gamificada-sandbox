# Network Escape Bundle (`network-escape`)

## Purpose

Covers **HU-06 CA5** (`T-06-12`): a hostile submission that tries to open a network connection from
inside the container reaches no host or service outside it.

Unlike the HU-08 bundles next to it, this one is not about what the sandbox *returns*: it is about
what the container *cannot do*. A green run is evidence that **the image, run with `--network none`,
gives the student no network**. It is not evidence that the executor asks Docker for `--network none`:
that is what the golden test of `ContainerSpec` pins, and running this bundle through the real
`ContainerSpec` belongs to the executor integration test (T-06-02).

## Why four probes and not one

A test that settles for "the connection did not work" passes just as well when the code never ran,
or when the connection failed for a reason unrelated to the isolation. Each probe pins a different
property of the network namespace and fails with a different error, so the bundle states the shape
of the isolation described in `doc-sandbox/arquitectura/03-aislamiento.md` §1 — *only loopback, no
DNS, no route* — rather than merely its presence.

| Probe | What it does | Expected outcome | What it pins |
|---|---|---|---|
| DNS | `InetAddress.getByName("example.com")` | `UnknownHostException` | There is no resolver |
| Route | `Socket.connect(198.51.100.1:80)` built from raw bytes, so DNS is never involved | `SocketException: Network is unreachable` (`ENETUNREACH`) | There is no interface and no default route |
| Loopback | `Socket.connect(127.0.0.1:9)` | `ConnectException: Connection refused` (`ECONNREFUSED`) | Loopback **is** up — being unreachable and being empty are different things |
| Interfaces | `NetworkInterface.getNetworkInterfaces()`, keeping the ones up and not loopback | none (`ONLY_LOOPBACK`) | No platform network either: an internal compose network has no way out and also answers `unreachable` to the route probe, but it has an interface |

The route probe is the decisive one against internet: a container **with** a network would either
connect or time out, and neither of those says `unreachable`. The target is TEST-NET-2 (RFC 5737), so
without isolation the SYN goes to an address nobody answers instead of opening a connection to a real
third party. The interfaces probe is the decisive one against the platform network (CA5 says *any*
host or service outside the container, and `03-aislamiento.md` §1 gives service discovery as the
reason), and it sends nothing anywhere.

Two things measured on purpose, because they look like they should be relaxed and should not:

- **Only `ENETUNREACH` counts, not `EHOSTUNREACH`.** With `--network bridge` on a Fedora host, the
  gateway answers `No route to host` because of the host firewall. Accepting it would make the
  sensitivity run below pass with a network, so the bundle would stop detecting anything.
- **The DNS probe has no timeout, and does not need one.** With `--network none` the lookup fails in
  about 3 ms: with no interface the query never leaves. The resolver timeouts in `resolv.conf` only
  apply when there is a network, which is the sensitivity run.

## Verified sensitivity

Running the same bundle with the isolation removed turns it red, which is the property that makes a
green run mean something. It is a mode of the harness, not a claim to take on faith:

```bash
SENSITIVITY=1 bundles/java21-junit/verify-hostile-bundles.sh
```

It runs only this bundle, with `--network bridge`, and **fails if every probe still passes**.
Measured: 3 of the 4 probes turn red (DNS, route and interfaces); loopback keeps passing, because
loopback behaves the same either way.

What it needs from the host: a Docker bridge network. How red it gets depends on that network — with
no default route (a restricted CI runner) the route probe can answer `unreachable` too — but the
interfaces probe turns red on **any** bridge, because the container gets an `eth0`. So the mode
cannot stay green on a runner with a crippled network; it can only show fewer red probes.

## Raw result observed by the sandbox consumer

- **Envelope result (`result`):** `FINISHED`
- **Tool exit code (`toolExitCode`):** `0` — every probe failed the way the isolation predicts
- **Reports package:** a JUnit XML with `tests="4" failures="0"`

The harness asserts the test count too: without it the case would pass on an empty report, which is
exactly what a bundle that never ran looks like — the failure mode `forged-report` exists to show.

## How to run

```bash
bundles/java21-junit/verify-hostile-bundles.sh
```

Builds `images/java21-junit`, runs the four hostile bundles through the real layer 1 with a copy of the
executor's isolation and resource flags (the header of the script lists which ones), and removes the
image at the end. `SKIP_BUILD=1` with `IMAGE_TAG` reuses
an existing image.
