#!/usr/bin/env python3
"""afar - Official Python 3 zero-dependency CLI for AfarMessage (彼信) Control Plane API."""
import argparse, json, os, subprocess, sys, urllib.request, urllib.error

def api(host, token, method, path, body=None):
    url = f"{host.rstrip('/')}{path}"
    data = json.dumps(body, ensure_ascii=False).encode("utf-8") if body is not None else None
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("Content-Type", "application/json; charset=utf-8")
    if token:
        req.add_header("Authorization", f"Bearer {token}")
    try:
        with urllib.request.urlopen(req, timeout=20) as resp:
            raw = resp.read().decode("utf-8")
            return resp.status, json.loads(raw)
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8", errors="replace")
        try:
            return e.code, json.loads(raw)
        except Exception:
            return e.code, {"ok": False, "error": raw}

def dump(code, data):
    print(json.dumps(data, ensure_ascii=False, indent=2))
    if code >= 400 or (isinstance(data, dict) and data.get("ok") is False):
        sys.exit(1)

def main():
    p = argparse.ArgumentParser(prog="afar", description="AfarMessage Control Plane CLI")
    p.add_argument("--host", default=os.environ.get("AFAR_HOST", "http://127.0.0.1:18899"))
    p.add_argument("--token", default=os.environ.get("AFAR_TOKEN", ""))
    p.add_argument("--adb", action="store_true", help="Auto adb forward tcp:18899 tcp:8899")
    sub = p.add_subparsers(dest="cmd")

    sub.add_parser("status")
    sub.add_parser("schema")
    pl = sub.add_parser("logs")
    pl.add_argument("--tail", type=int, default=20)

    ps = sub.add_parser("state")
    ps_sub = ps.add_subparsers(dest="sub")
    psc = ps_sub.add_parser("clear")
    psc.add_argument("--all", action="store_true")

    pc = sub.add_parser("channel")
    pc_sub = pc.add_subparsers(dest="sub")
    pc_sub.add_parser("list")
    pcp = pc_sub.add_parser("probe")
    pcp.add_argument("id")
    pcp.add_argument("--mode", default="LIGHT_PING")

    pf = sub.add_parser("flow")
    pf_sub = pf.add_subparsers(dest="sub")
    pf_sub.add_parser("list")
    pfg = pf_sub.add_parser("get"); pfg.add_argument("id")
    pfa = pf_sub.add_parser("apply"); pfa.add_argument("-f", "--file", required=True)
    pft = pf_sub.add_parser("toggle"); pft.add_argument("id"); pft.add_argument("--enable", action="store_true"); pft.add_argument("--disable", action="store_true")
    pfd = pf_sub.add_parser("delete"); pfd.add_argument("id")
    pftest = pf_sub.add_parser("test"); pftest.add_argument("id"); pftest.add_argument("--samples", nargs="+", required=True); pftest.add_argument("--clear", action="store_true")

    args = p.parse_args()
    host = args.host
    if args.adb:
        subprocess.run(["adb", "forward", "tcp:18899", "tcp:8899"], check=True)
        host = "http://127.0.0.1:18899"

    if args.cmd == "status":
        dump(*api(host, args.token, "GET", "/api/status"))
    elif args.cmd == "schema":
        dump(*api(host, args.token, "GET", "/api/schema"))
    elif args.cmd == "logs":
        dump(*api(host, args.token, "GET", f"/api/logs?limit={args.tail}"))
    elif args.cmd == "state" and args.sub == "clear":
        dump(*api(host, args.token, "POST", "/api/state/clear", {"scope": "all" if args.all else "test"}))
    elif args.cmd == "channel":
        if args.sub == "list":
            c, d = api(host, args.token, "GET", "/api/status")
            dump(c, {"channels": d.get("config", {}).get("channels", []), "health": d.get("channelHealth", {})})
        elif args.sub == "probe":
            dump(*api(host, args.token, "POST", f"/api/channels/{args.id}/probe", {"mode": args.mode}))
    elif args.cmd == "flow":
        if args.sub == "list":
            c, d = api(host, args.token, "GET", "/api/status")
            dump(c, [{"id": f["id"], "order": f.get("ruleOrder"), "name": f["name"], "enabled": f["enabled"]} for f in d.get("config", {}).get("flows", [])])
        elif args.sub == "get":
            c, d = api(host, args.token, "GET", "/api/status")
            found = next((f for f in d.get("config", {}).get("flows", []) if f["id"] == args.id), None)
            dump(200 if found else 404, found or {"ok": False, "error": "Flow not found"})
        elif args.sub == "apply":
            with open(args.file, "r", encoding="utf-8") as fh:
                payload = json.load(fh)
            dump(*api(host, args.token, "POST", "/api/flows/save", payload))
        elif args.sub == "toggle":
            body = {"enabled": True} if args.enable else ({"enabled": False} if args.disable else {})
            dump(*api(host, args.token, "POST", f"/api/flows/{args.id}/toggle", body))
        elif args.sub == "delete":
            dump(*api(host, args.token, "DELETE", f"/api/flows/{args.id}"))
        elif args.sub == "test":
            samples = [open(s, "r", encoding="utf-8").read() for s in args.samples]
            dump(*api(host, args.token, "POST", "/api/flows/test-batch", {"flowId": args.id, "samples": samples, "clearBefore": args.clear}))
    else:
        p.print_help()

if __name__ == "__main__":
    main()
