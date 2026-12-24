"""Apply the database migrations and grants of docs/deploy-checklist.md sections 2 and 3 to a hosted database.

The connection comes from a file outside the repository, so no password passes through the command line or chat:

    PGHOST=...            host of the Aiven service
    PGPORT=...            port
    PGDATABASE=...        for example trustbook_uat
    PGUSER=...            the database owner (avnadmin), not the application role
    PGPASSWORD=...
    APP_ROLE=...          the application role, for example trustbook_uat_app
    PGSSLMODE=require     optional, require by default

Usage:
    python deploy/render/apply-migrations.py PATH_TO_ENV_FILE [--check | --grants-only] [--seed-uat]

--check        lists which TrustBook schemas and tables exist, changes nothing
--grants-only  runs grants.sql only, for a database restored from a dump made with --no-privileges
--seed-uat  after the migrations, adds the UAT price list and a receiving account with a NAPAS BIN when none exist
            (synthetic values, for a test database only; never on production)
"""
import os
import shutil
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
DB = ROOT / 'src' / 'main' / 'resources' / 'db'
ORDER = ['portal-v2', 'commerce', 'purchase-workflow', 'purchase-ledger', 'uat-workflow', 'commerce-v2', 'commerce-v3', 'product-v1', 'catalog-template-tt99', 'product-v2', 'product-v3', 'product-v4', 'product-v5', 'portal-voucher-data-v1', 'portal-partner-v1', 'portal-voucher-entry-v1', 'portal-voucher-numbering-v1', 'purchase-api-v1', 'portal-read-v1', 'portal-work-v1', 'portal-actions-v1', 'portal-access-v1', 'portal-invoice-v1', 'portal-units-v1', 'portal-user-v1', 'portal-period-v1', 'portal-notices-v1', 'portal-onboarding-v1', 'portal-review-v1', 'portal-catalog-access-v1', 'portal-membership-v1', 'portal-account-v1', 'portal-opening-v1', 'portal-catalog-v1', 'portal-auth-v1', 'portal-lookup-v1', 'portal-metadata-v1', 'commerce-mail-v1', 'commerce-payment-v1', 'commerce-queue-v1', 'commerce-staff-v1', 'commerce-book-v1', 'commerce-approval-v1', 'commerce-billing-v1', 'commerce-order-v1', 'commerce-settlement-v1', 'commerce-signup-v1', 'commerce-invitation-v1', 'commerce-enrollment-v1', 'commerce-opsmail-v1', 'commerce-provider-v1', 'commerce-proposal-v1', 'commerce-registration-v1', 'commerce-console-v1', 'commerce-cashdesk-v1', 'portal-partner-search-v1', 'portal-ba1712-b4r3-v1', 'portal-ba1712-c2-v1', 'portal-ba1712-c3-v1', 'portal-ba1712-c4-v1', 'commerce-ba1712-trial-v1', 'portal-ba1712-fixa-v1', 'portal-year-v1', 'portal-ba1712-fixb-v1', 'portal-asset-v1', 'commerce-refund-v1', 'portal-ba1712-ct03-v1', 'portal-ba1712-item-legacy-v1', 'portal-ba1712-cost-year-v1', 'portal-ba1712-review-warnings-v1', 'portal-ba1712-review-names-v1']
KEYS = ('PGHOST', 'PGPORT', 'PGDATABASE', 'PGUSER', 'PGPASSWORD', 'APP_ROLE')

SEED_UAT = """
BEGIN;
insert into commerce.offer(plan,version,monthly,tax_label,tax_bps,units,seats,terms_version,terms,bank_name,bank_account,beneficiary,enabled)
select plan,'uat-1',price,'Thuế minh họa',0,units,seats,'uat-v1','Điều khoản thử nghiệm cho môi trường UAT.','Ngân hàng thử','000000','Bên nhận thử',true
from (values ('Mini',149000,1,2),('Basic',499000,1,5),('Pro',1999000,5,20),('Partner',1499000,10,10)) as p(plan,price,units,seats)
where not exists(select 1 from commerce.offer);
insert into commerce.bank_account(id,bin,bank_name,account_no,holder,state,proposed_by,decided_by,decided_at,note)
select gen_random_uuid(),'970436','Ngân hàng thử','000000','Bên nhận thử','active','uat-seed','uat-seed-approved',now(),'Dữ liệu thử UAT'
where not exists(select 1 from commerce.bank_account where state='active');
update commerce.bank_account set bin='970436' where state='active' and bin is null and note like 'Lấy từ commerce.offer%'
  and exists(select 1 from commerce.offer where version='uat-1');
COMMIT;
"""

CHECK = """
select n.nspname as schema, count(c.oid) as tables
from pg_namespace n left join pg_class c on c.relnamespace=n.oid and c.relkind='r'
where n.nspname in ('portal_v2','purchase','commerce') group by n.nspname order by 1;
select to_regclass('commerce.mail_outbox') is not null as has_v3, to_regclass('commerce.receipt_case') is not null as has_v2,
       (select count(*) from pg_proc where proname like 'sp_cate_%') as catalog_procedures;
"""


def settings(path):
    values = {}
    for line in Path(path).read_text(encoding='utf-8-sig').splitlines():
        line = line.strip()
        if line and not line.startswith('#') and '=' in line:
            key, value = line.split('=', 1)
            values[key.strip()] = value.strip().strip('"').strip("'")
    missing = [k for k in KEYS if not values.get(k)]
    if missing:
        sys.exit('Missing in ' + str(path) + ': ' + ', '.join(missing))
    return values


def psql():
    found = shutil.which('psql')
    if found:
        return found
    for version in ('18', '17', '16'):
        candidate = Path('C:/Program Files/PostgreSQL') / version / 'bin' / 'psql.exe'
        if candidate.is_file():
            return str(candidate)
    sys.exit('psql not found')


def run(binary, env, args, sql=None):
    command = [binary, '-X', '-v', 'ON_ERROR_STOP=1', *args]
    result = subprocess.run(command, env=env, input=sql, text=True, encoding='utf-8', capture_output=True)
    if result.returncode != 0:
        # psql errors name the statement, never the password, which only lives in the environment.
        sys.exit('Failed: ' + ' '.join(args) + '\n' + result.stderr.strip())
    return result.stdout


def main():
    args = [a for a in sys.argv[1:] if not a.startswith('--')]
    if len(args) != 1:
        sys.exit(__doc__)
    values = settings(args[0])
    env = dict(os.environ, PGHOST=values['PGHOST'], PGPORT=values['PGPORT'], PGDATABASE=values['PGDATABASE'],
               PGUSER=values['PGUSER'], PGPASSWORD=values['PGPASSWORD'], PGSSLMODE=values.get('PGSSLMODE', 'require'),
               PGCLIENTENCODING='UTF8')
    binary = psql()
    print(run(binary, env, ['-c', CHECK]))
    if '--check' in sys.argv:
        return
    for name in ([] if '--grants-only' in sys.argv else ORDER):
        # purchase-workflow.sql creates the purchase schema and is meant to run once; every other file can run again.
        if name == 'purchase-workflow' and run(binary, env, ['-XAtc', "select to_regclass('purchase.unit') is not null"]).strip() == 't':
            print('skipped purchase-workflow.sql, the purchase schema already exists')
            continue
        run(binary, env, ['-q', '-f', str(DB / (name + '.sql'))])
        print('applied', name + '.sql')
    if '--seed-uat' in sys.argv:
        run(binary, env, ['-q'], SEED_UAT)
        print('seeded UAT price list and receiving account where missing')
    run(binary, env, ['-q', '-v', 'app_role=' + values['APP_ROLE'], '-f', str(DB / 'grants.sql')])
    print('applied grants.sql for', values['APP_ROLE'])
    print(run(binary, env, ['-c', CHECK]))


if __name__ == '__main__':
    main()
