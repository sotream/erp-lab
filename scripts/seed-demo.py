#!/usr/bin/env python3
"""Seed freshly generated demo data for both demo tenants through the gateway API: scripts/seed-demo.py [--seed N]

Needs the stack up (scripts/infra.sh up --app) and tenants with no customers yet. Everything is created by the real
API and sagas. The API refuses past start dates, so for history the script then moves the dates of some signed
contracts back with SQL, and restarts billing-service so that its job marks overdue invoices and writes late fees.
ERP_ROOT points at another checkout that holds the running stack's .env.
"""

import argparse
import html
import http.cookiejar
import json
import os
import random
import re
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from datetime import date, timedelta
from pathlib import Path

ROOT = Path(os.environ.get("ERP_ROOT", Path(__file__).resolve().parent.parent))
ENV = dict(line.split("=", 1) for line in (ROOT / ".env").read_text().splitlines()
           if "=" in line and not line.startswith("#"))
BASE = f"http://localhost:{ENV.get('SHELL_PORT', '3000')}"
TENANTS = {"acme": "", "beta": "beta-"}  # tenant id -> user name prefix
TODAY = date.today()


class Client:
    """A signed-in browser session: BFF cookies plus the CSRF header."""

    def __init__(self, user):
        self.jar = http.cookiejar.CookieJar()
        self.opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(self.jar))
        page = self.opener.open(f"{BASE}/oauth2/authorization/keycloak").read().decode()
        action = re.search(r'action="([^"]+)"', page) or re.search(r'"loginAction":\s*"([^"]+)"', page)
        if not action:
            sys.exit("no sign-in form in the Keycloak page")
        form = urllib.parse.urlencode({"username": user, "password": ENV["ERP_DEV_PASSWORD"]}).encode()
        url = html.unescape(action.group(1)).replace("\\/", "/")
        done = self.opener.open(url, form)
        if "login=ok" not in done.geturl():
            sys.exit(f"sign-in failed for {user}")

    def call(self, method, path, body=None):
        data = None if body is None else json.dumps(body).encode()
        for _ in range(8):
            xsrf = next((c.value for c in self.jar if c.name == "XSRF-TOKEN"), "")
            req = urllib.request.Request(BASE + path, data=data, method=method, headers={
                "Content-Type": "application/json", "Accept": "application/json", "X-XSRF-TOKEN": xsrf})
            try:
                with self.opener.open(req, timeout=60) as res:
                    raw = res.read()
                    return json.loads(raw) if raw else None
            except urllib.error.HTTPError as e:
                if e.code == 429:  # write rate limit per user
                    time.sleep(int(e.headers.get("Retry-After", "2")) + 1)
                    continue
                raise RuntimeError(f"{method} {path}: {e.code} {e.read().decode()[:400]}") from None
        raise RuntimeError(f"{method} {path}: still rate limited")

    def all(self, path):
        sep = "&" if "?" in path else "?"
        return self.call("GET", f"{path}{sep}size=100")["items"]


def wait(what, probe, timeout=120):
    end = time.time() + timeout
    while time.time() < end:
        try:
            value = probe()
            if value:
                return value
        except (RuntimeError, urllib.error.URLError):
            pass
        time.sleep(1)
    sys.exit(f"timed out waiting for {what}")


def compose(*args, stdin=None):
    return subprocess.run(["docker", "compose", *args], cwd=ROOT, input=stdin, text=True, check=True,
                          stdout=subprocess.PIPE).stdout


def sql(db, statements):
    compose("exec", "-T", "postgres", "psql", "-v", "ON_ERROR_STOP=1", "-q", "-U", "postgres", "-d", db,
            stdin="begin;\n" + "\n".join(statements) + "\ncommit;\n")


FIRST = ["Anna", "Jonas", "Maria", "Lukas", "Sofia", "Felix", "Lea", "Paul", "Mila", "Noah", "Emilia", "Ben",
         "Clara", "David", "Hanna", "Julian", "Laura", "Moritz", "Nina", "Oskar", "Elif", "Marek", "Ines", "Tariq"]
LAST = ["Becker", "Weber", "Schmidt", "Fischer", "Wagner", "Hoffmann", "Koch", "Richter", "Klein", "Wolf",
        "Neumann", "Schwarz", "Zimmermann", "Braun", "Krause", "Hartmann", "Lange", "Werner", "Yilmaz", "Novak"]
FIRMS = ["Nordlicht", "Rheinblick", "Alpenhof", "Hafenkante", "Sonnenfeld", "Brückner", "Elbwerk", "Tannenberg",
         "Kupferhaus", "Seewind", "Morgenrot", "Steinbach"]
TRADES = ["Logistik GmbH", "Bau AG", "Pflegedienst GmbH", "Elektro KG", "Catering GmbH", "IT Services GmbH"]
MODELS = [("Volkswagen", "Golf", 32990), ("Volkswagen", "Passat", 41500), ("Skoda", "Octavia", 29900),
          ("BMW", "320d", 48500), ("Audi", "A4", 44900), ("Toyota", "Corolla", 27500), ("Renault", "Clio", 18500),
          ("Tesla", "Model 3", 42990), ("Ford", "Transit", 39800), ("Opel", "Astra", 24500),
          ("Mercedes-Benz", "C 200", 52900), ("Hyundai", "Kona", 28900), ("Kia", "Ceed", 23900),
          ("Volvo", "XC40", 45900), ("Peugeot", "3008", 36400), ("Cupra", "Born", 38900)]
DAMAGES = ["Scratch on rear bumper", "Cracked windscreen", "Dented passenger door", "Torn driver seat",
           "Kerbed alloy wheel"]

# (months the contract started in the past, term, payment behaviour, what happens afterwards)
PLAN = [
    (8, 36, "good", None), (6, 24, "good", "mileage"), (5, 48, "late", None), (4, 36, "late", "waive"),
    (3, 24, "partial", None), (10, 36, "good", "credit"), (11, 12, "good", "buyout"), (7, 24, "good", "return"),
    (9, 36, "good", "return-damaged"), (2, 60, "late", None), (1, 36, "good", None), (0, 24, "none", None),
]


def seed_tenant(tenant, prefix, rnd):
    who = {r: Client(prefix + r) for r in ("fleet", "sales", "credit", "accountant", "admin")}
    fleet, sales, credit, accountant = who["fleet"], who["sales"], who["credit"], who["accountant"]
    if sales.call("GET", "/api/customers?size=1")["total"]:
        sys.exit(f"tenant {tenant} already has customers; run scripts/infra.sh reset first")

    vehicles = []
    for _ in range(rnd.randint(30, 34)):
        make, model, price = rnd.choice(MODELS)
        vehicles.append(fleet.call("POST", "/api/fleet/vehicles", {
            "vin": "".join(rnd.choices("ABCDEFGHJKLMNPRSTUVWXYZ0123456789", k=17)), "make": make, "model": model,
            "year": rnd.randint(TODAY.year - 3, TODAY.year), "listPrice": round(price * rnd.uniform(0.9, 1.12), -1),
            "mileageKm": rnd.choice([0, rnd.randint(10, 200), rnd.randint(2000, 60000)])}))
    stock = list(vehicles)

    customers = []
    names = rnd.sample([(f, l) for f in FIRST for l in LAST], rnd.randint(16, 20))
    for first, last in names:
        customers.append(sales.call("POST", "/api/customers", {
            "kind": "PERSON", "firstName": first, "lastName": last,
            "dateOfBirth": str(date(rnd.randint(1960, 2002), rnd.randint(1, 12), rnd.randint(1, 28))),
            "email": f"{first}.{last}@{tenant}.example.com".lower()}))
    for i, firm in enumerate(rnd.sample(FIRMS, rnd.randint(5, 7))):
        customers.append(sales.call("POST", "/api/customers", {
            "kind": "COMPANY", "companyName": f"{firm} {rnd.choice(TRADES)}",
            "registrationNumber": f"HRB {rnd.randint(10000, 99999)}{i}",
            "email": f"office{i}@{tenant}-firms.example.com"}))

    def apply(burden, term):
        customer, vehicle = rnd.choice(customers), stock.pop()
        price = float(vehicle["listPrice"])
        down = round(price * rnd.uniform(0.12, 0.25), -2)
        obligations = rnd.randrange(100, 900, 50)
        if customer["kind"] == "COMPANY":
            burden, obligations = burden * 0.25, obligations * 4
        income = round((obligations + (price - down) / term) / burden, 2)
        app = sales.call("POST", "/api/applications", {
            "customerId": customer["id"], "vehicleId": vehicle["id"], "termMonths": term, "downPayment": down,
            "monthlyIncome": income, "monthlyObligations": obligations})
        return app, vehicle

    def decide(app, decision, reason):
        credit.call("POST", f"/api/applications/{app['id']}/decision",
                    {"decision": decision, "reason": reason, "version": app["version"]})

    def contract(term):
        app, vehicle = apply(rnd.uniform(0.2, 0.3), term)
        if app["status"] != "APPROVED":
            raise RuntimeError(f"expected an approved application, got {app['status']}")
        c = sales.call("POST", "/api/contracts", {
            "applicationId": app["id"], "residualPercent": rnd.choice([20, 25, 30]),
            "kmPerYear": rnd.choice([10000, 15000, 20000, 30000]), "startDate": str(TODAY)})
        return c, vehicle

    def get(cid):
        return sales.call("GET", f"/api/contracts/{cid}")

    def sign(c):
        sales.call("POST", f"/api/contracts/{c['id']}/sign", {"version": c["version"]})
        wait("signing", lambda: get(c["id"])["status"] == "SIGNED")
        wait("invoices", lambda: accountant.call(
            "GET", f"/api/billing/invoices?contractId={c['id']}&size=1")["total"])

    # applications that stay without a contract: open reviews, rejections, one approved and waiting
    for burden in (0.42, 0.45, 0.47):
        apply(burden, 36)
    apply(0.8, 24)
    decide(apply(0.44, 48)[0], "REJECTED", "Income proof does not support the instalment")
    apply(0.25, 36)

    contract(36)  # stays DRAFT
    c, _ = contract(24)
    sales.call("POST", f"/api/contracts/{c['id']}/cancel", {"version": c["version"], "reason": "Customer withdrew"})

    active = []
    for months, term, pays, then in PLAN:
        c, vehicle = contract(term)
        sign(c)
        active.append((c["id"], vehicle["id"], months, pays, then))

    # history: move the dates of the older contracts back
    by_db = {"contract": [], "billing": [], "fleet": []}
    for cid, _, months, _, _ in active:
        if not months:
            continue
        back = f"interval '{months} months {rnd.randint(2, 20)} days'"
        by_db["contract"] += [
            f"update contract set start_date = start_date - {back}, created_at = created_at - {back}, "
            f"signed_at = signed_at - {back} where id = '{cid}';",
            f"update contract_schedule_row set due_date = due_date - {back} where contract_id = '{cid}';"]
        due = f"(due_date - {back})::date"
        by_db["billing"].append(
            f"update invoice set due_date = {due}, issue_date = {due} - 14, "
            f"status = case when {due} - 14 <= current_date then 'ISSUED' else status end, "
            f"issued_on = case when {due} - 14 <= current_date then {due} - 14 end, "
            f"version = version + 1 where contract_id = '{cid}';")
        by_db["fleet"].append(
            f"update vehicle set lease_start_date = lease_start_date - {back} where contract_id = '{cid}';")
    for db, statements in by_db.items():
        sql(db, statements)

    for cid, _, _, pays, _ in active:
        if pays == "none":
            continue
        issued = [i for i in accountant.all(f"/api/billing/invoices?contractId={cid}") if i["status"] == "ISSUED"]
        past = [i for i in issued if date.fromisoformat(i["dueDate"]) < TODAY]
        unpaid = rnd.randint(1, 2) if pays == "late" else 0
        for n, inv in enumerate(past[:len(past) - unpaid]):
            amount = float(inv["outstanding"])
            if pays == "partial" and n == len(past) - 1:
                amount = round(amount / 2, 2)
            paid_on = max(date.fromisoformat(inv["issueDate"]),
                          date.fromisoformat(inv["dueDate"]) - timedelta(days=rnd.randint(0, 6)))
            who["accountant" if n % 2 else "admin"].call("POST", f"/api/billing/invoices/{inv['id']}/payments", {
                "amount": amount, "paidOn": str(paid_on), "version": inv["version"]})
    return who, active, stock


def finish_tenant(who, active, stock, rnd):
    """Runs after the billing job: fee waiver, credit note, mileage, returns, buyout, workshop and sale."""
    fleet, sales, accountant = who["fleet"], who["sales"], who["accountant"]
    for cid, vid, months, _, then in active:
        if then in ("waive", "credit"):
            wanted = "OVERDUE" if then == "waive" else "PAID"
            inv = next(i for i in accountant.all(f"/api/billing/invoices?contractId={cid}") if i["status"] == wanted)
            if then == "waive":
                accountant.call("POST", f"/api/billing/invoices/{inv['id']}/fee-waiver",
                                {"reason": "Bank delay confirmed by the customer", "version": inv["version"]})
            else:
                accountant.call("POST", f"/api/billing/invoices/{inv['id']}/credit-notes", {
                    "amount": 45.00, "reason": "Goodwill for a workshop delay", "version": inv["version"]})
            continue
        if then in (None,):
            continue
        vehicle = fleet.call("GET", f"/api/fleet/vehicles/{vid}")
        km = vehicle["mileageKm"] + months * rnd.randint(800, 1900)
        if then == "mileage":
            fleet.call("POST", f"/api/fleet/vehicles/{vid}/mileage", {"mileageKm": km, "version": vehicle["version"]})
        elif then == "buyout":
            c = sales.call("GET", f"/api/contracts/{cid}")
            sales.call("POST", f"/api/contracts/{cid}/buyout", {"version": c["version"]})
        else:
            damages = [] if then == "return" else [
                {"description": d, "amount": f"{rnd.randint(120, 900)}.00"} for d in rnd.sample(DAMAGES, 2)]
            fleet.call("POST", f"/api/fleet/vehicles/{vid}/return",
                       {"version": vehicle["version"], "odometerKm": km, "damages": damages})
    for status in ("IN_SERVICE", "IN_SERVICE", "SOLD"):
        v = stock.pop()
        fleet.call("POST", f"/api/fleet/vehicles/{v['id']}/status", {"status": status, "version": v["version"]})


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--seed", type=int, default=random.randrange(10**6), help="repeat a data set")
    args = parser.parse_args()
    print(f"seed {args.seed}")
    rnd = random.Random(args.seed)
    seeded = {t: seed_tenant(t, p, rnd) for t, p in TENANTS.items()}

    compose("restart", "billing-service")  # the job runs at start-up: overdue and late fees
    compose("up", "-d", "--wait", "--no-deps", "billing-service")
    for tenant, (who, active, stock) in seeded.items():
        wait("the billing job", lambda: who["accountant"].call(
            "GET", "/api/billing/invoices?status=OVERDUE&size=1")["total"])
        finish_tenant(who, active, stock, rnd)
        print(f"{tenant}: done")


if __name__ == "__main__":
    main()
