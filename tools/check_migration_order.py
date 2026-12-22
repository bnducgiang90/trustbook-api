"""Applies the migrations of deploy/render/apply-migrations.py (ORDER) to a database that has nothing of the portal yet,
on a temporary PostgreSQL cluster of its own. It proves that every file only needs what an earlier file made.

Needs: initdb, pg_ctl, psql (PATH, or C:/Program Files/PostgreSQL/<version>/bin) and a schema-only dump of the legacy
`public` schema, because Git has no baseline of it:

    pg_dump -h <host> -p <port> -U <user> -d <database> --schema-only --schema=public --no-owner --no-privileges -f legacy-public.sql
    python tools/check_migration_order.py --legacy-dump legacy-public.sql [--first-checkout DIR] [--keep]

The dump may come from a database that already has the migrations: what the migrations add to `public` (columns,
tables, functions, triggers) is stripped first, so that the base looks like the legacy database.

Steps, each one stops the run when it fails:
  1. fresh database: ORDER once, then ORDER again (every file must run twice);
  2. with --first-checkout DIR (a checkout of an older commit, for example fe1b13d, the release on UAT): a fresh
     database gets the ORDER of that checkout first, then the ORDER of this repository, then this one again.

check_function_bodies stays on, so a SQL function that reads a column or table made by a later file fails here.
The cluster is temporary, listens on 127.0.0.1 only, and is removed at the end. It never connects to anything else.
"""
import argparse
import glob
import os
import re
import shutil
import socket
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DATABASE = 'order_check'
OWNER = 'order_owner'


def find_binary(name):
    found = shutil.which(name)
    if found:
        return found
    candidates = sorted(glob.glob('C:/Program Files/PostgreSQL/*/bin/' + name + '.exe'), reverse=True)
    if not candidates:
        sys.exit('Cannot find ' + name + ' (PATH or C:/Program Files/PostgreSQL/*/bin)')
    return candidates[0]


def order_of(checkout):
    source = (checkout / 'deploy' / 'render' / 'apply-migrations.py').read_text(encoding='utf-8')
    listing = re.search(r'ORDER = \[(.*?)\]', source, re.S).group(1)
    return re.findall(r"'([^']+)'", listing)


def free_port():
    with socket.socket() as probe:
        probe.bind(('127.0.0.1', 0))
        return probe.getsockname()[1]


class Cluster:
    def __init__(self, keep):
        self.keep = keep
        self.dir = tempfile.mkdtemp(prefix='order-check-')
        self.port = free_port()
        self.psql_path = find_binary('psql')
        self.ctl = find_binary('pg_ctl')
        subprocess.run([find_binary('initdb'), '-D', self.dir + '/data', '-U', OWNER, '-A', 'trust', '-E', 'UTF8',
                        '--locale=C'], check=True, capture_output=True)
        subprocess.run([self.ctl, 'start', '-D', self.dir + '/data', '-l', self.dir + '/log.txt', '-w',
                        '-o', f'-p {self.port} -c listen_addresses=127.0.0.1'], check=True,
                       stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        self.psql('-d', 'postgres', '-c', f'CREATE DATABASE {DATABASE}')

    def psql(self, *args, quiet=True):
        command = [self.psql_path, '-X', '-q', '-h', '127.0.0.1', '-p', str(self.port), '-U', OWNER, *args]
        return subprocess.run(command, capture_output=True, text=True, encoding='utf-8', errors='replace',
                              env=dict(os.environ, PGCLIENTENCODING='UTF8'))

    def reset(self):
        self.psql('-d', 'postgres', '-c', f'DROP DATABASE IF EXISTS {DATABASE} WITH (FORCE)')
        self.psql('-d', 'postgres', '-c', f'CREATE DATABASE {DATABASE}')

    def close(self):
        subprocess.run([self.ctl, 'stop', '-D', self.dir + '/data', '-m', 'immediate', '-w'],
                       stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        if self.keep:
            print('Cluster kept in', self.dir, 'port', self.port)
        else:
            shutil.rmtree(self.dir, ignore_errors=True)


def migration_added_to_public(checkout):
    """Columns the migrations add to legacy tables, and the tables and functions they make in public."""
    columns, objects = [], []
    for name in order_of(checkout):
        text = re.sub(r'--[^\n]*', '', (checkout / 'src' / 'main' / 'resources' / 'db' / (name + '.sql')).read_text(encoding='utf-8'))
        for table, body in re.findall(r'ALTER TABLE\s+(?:IF EXISTS\s+)?public\.(\w+)(.*?);', text, re.S | re.I):
            columns += [(table, column) for column in re.findall(r'ADD COLUMN IF NOT EXISTS\s+(\w+)', body, re.I)]
        objects += [('TABLE', t) for t in re.findall(r'CREATE TABLE(?: IF NOT EXISTS)?\s+public\.(\w+)', text, re.I)]
        objects += [('FUNCTION', t) for t in re.findall(r'CREATE (?:OR REPLACE )?FUNCTION\s+public\.(\w+)', text, re.I)]
    return columns, objects


def make_base(cluster, dump, checkout):
    """A database with the legacy `public` schema and nothing of the portal."""
    cluster.reset()
    for extension in ('pgcrypto', 'uuid-ossp'):  # the legacy tables use them, a schema-only dump does not carry them
        cluster.psql('-d', DATABASE, '-c', 'CREATE EXTENSION "%s" SCHEMA public' % extension)
    cluster.psql('-d', DATABASE, '-f', str(dump))  # triggers on portal functions fail here, on purpose
    columns, objects = migration_added_to_public(checkout)
    triggers = cluster.psql('-d', DATABASE, '-At', '-F', ' ', '-c',
                            "select tgname, tgrelid::regclass::text from pg_trigger where not tgisinternal").stdout
    strip = ['DROP TRIGGER IF EXISTS %s ON %s;' % tuple(line.split(' ', 1)) for line in triggers.strip().splitlines()]
    strip += ['DROP %s IF EXISTS public.%s CASCADE;' % (kind, name) if kind == 'TABLE' else
              'DROP FUNCTION IF EXISTS public.%s CASCADE;' % name for kind, name in objects]
    strip += ['ALTER TABLE IF EXISTS public.%s DROP COLUMN IF EXISTS %s CASCADE;' % pair for pair in columns]
    result = cluster.psql('-d', DATABASE, '-c', '\n'.join(strip))
    portal = cluster.psql('-d', DATABASE, '-At', '-c',
                          "select count(*) from pg_namespace where nspname in ('portal_v2','purchase','commerce')").stdout.strip()
    tables = cluster.psql('-d', DATABASE, '-At', '-c', "select count(*) from pg_tables where schemaname='public'").stdout.strip()
    if portal != '0' or tables == '0':
        sys.exit('Base is not a legacy database (portal schemas %s, public tables %s)\n%s' % (portal, tables, result.stderr[:500]))
    print('  base ready: %s legacy tables in public, no portal schema' % tables)


def apply_order(cluster, checkout, label):
    for name in order_of(checkout):
        if name == 'purchase-workflow' and cluster.psql('-d', DATABASE, '-At', '-c',
                                                        "select to_regclass('purchase.unit') is not null").stdout.strip() == 't':
            continue  # runs once, like apply-migrations.py
        result = cluster.psql('-d', DATABASE, '-v', 'ON_ERROR_STOP=1', '-f',
                              str(checkout / 'src' / 'main' / 'resources' / 'db' / (name + '.sql')))
        if result.returncode != 0:
            print('  FAIL %s at %s.sql' % (label, name))
            print('  ' + result.stderr.strip().replace('\n', '\n  ')[:1200])
            return False
    print('  ok   %s: %d files' % (label, len(order_of(checkout))))
    return True


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument('--legacy-dump', required=True, type=Path)
    parser.add_argument('--first-checkout', type=Path, help='checkout of an older commit applied before this repository')
    parser.add_argument('--keep', action='store_true')
    arguments = parser.parse_args()
    cluster = Cluster(arguments.keep)
    good = True
    try:
        print('1. fresh database, ORDER twice')
        make_base(cluster, arguments.legacy_dump, ROOT)
        good = apply_order(cluster, ROOT, 'first run') and apply_order(cluster, ROOT, 'second run')
        if good and arguments.first_checkout:
            print('2. database at the older release, then this repository')
            make_base(cluster, arguments.legacy_dump, ROOT)
            older = arguments.first_checkout.resolve()
            good = (apply_order(cluster, older, 'older release') and apply_order(cluster, ROOT, 'this repository')
                    and apply_order(cluster, ROOT, 'this repository again'))
    finally:
        cluster.close()
    print('PASS' if good else 'FAIL')
    sys.exit(0 if good else 1)


if __name__ == '__main__':
    main()
