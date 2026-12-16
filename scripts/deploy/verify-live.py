"""Run as root on the deployed server; use one temporary account and clean it up."""
import hashlib
import json
import secrets
import subprocess
import uuid
from pathlib import Path

import httpx


def sql(statement):
    return subprocess.run(
        ['mysql', '-NB', '--default-character-set=utf8mb4', 'neichang_space_java'],
        input=statement, text=True, check=True, capture_output=True,
    ).stdout.strip()


account = 'deploy-check-' + uuid.uuid4().hex + '@example.invalid'
password = secrets.token_urlsafe(24)
salt = secrets.token_hex(16)
encoded = salt + ':' + hashlib.scrypt(password.encode(), salt=salt.encode(), n=16384, r=8, p=1, dklen=64).hex()
user_id = int(sql("INSERT INTO users(account,name,password,role) VALUES('%s','Deployment verification','%s','member'); SELECT LAST_INSERT_ID();" % (account, encoded)))
checks = []


def passed(name, **details):
    checks.append({'check': name, 'status': 'passed', **details})
    print('PASS', name, json.dumps(details, ensure_ascii=False), flush=True)


try:
    with httpx.Client(base_url='https://amoksezwork.site', timeout=95, trust_env=False) as client:
        response = client.get('/api/library/books')
        assert response.status_code == 401
        passed('anonymous_business_api_denied')
        assert client.get('/internal/ai/recommendations/compute').status_code == 404
        passed('internal_api_blocked_at_proxy')
        config = client.get('/api/config').json()['data']
        assert config['demo'] is False and 'email' in config['codeChannels']
        passed('production_mode_and_email_channel')
        response = client.post('/api/login', json={'account': account, 'password': password})
        assert response.status_code == 200, response.status_code
        client.headers['Authorization'] = 'Bearer ' + response.json()['data']['accessToken']
        passed('password_login_over_https')
        me = client.get('/api/me')
        assert me.status_code == 200 and me.json()['data']['id'] == user_id
        passed('authenticated_identity')
        books = client.get('/api/library/books')
        assert books.status_code == 200 and books.json()['data']['items']
        passed('migrated_catalog_readable', count=len(books.json()['data']['items']))
        response = client.post('/api/ai/admin/statistics', json={})
        assert response.status_code == 403
        passed('reader_cannot_access_administration')
        response = client.post('/api/ai/user/recommendations', json={'text': 'Java 后端开发', 'limit': 5})
        assert response.status_code == 200, response.status_code
        result = response.json()['data']
        assert result['status'] == 'complete' and result['items'], result.get('status')
        passed('live_ai_recommendation_graph', count=len(result['items']), mode=result['status'])
        assert client.post('/api/logout', json={}).status_code == 200
        assert client.get('/api/me').status_code == 401
        passed('logout_invalidates_session')
finally:
    # Only rows belonging to this exact generated account are removed.
    sql(f"""
    START TRANSACTION;
    DELETE FROM recommendation_feedback WHERE user_id={user_id};
    DELETE FROM recommendation_items WHERE run_id IN (SELECT id FROM recommendation_runs WHERE user_id={user_id});
    DELETE FROM recommendation_runs WHERE user_id={user_id};
    DELETE FROM ai_runs WHERE user_id={user_id};
    DELETE FROM user_interest_preferences WHERE user_id={user_id};
    DELETE FROM user_book_favorites WHERE user_id={user_id};
    DELETE FROM auth_tokens WHERE user_id={user_id};
    DELETE FROM users WHERE id={user_id} AND account='{account}';
    COMMIT;
    """)
    assert sql(f"SELECT COUNT(*) FROM users WHERE id={user_id}") == '0'
    passed('temporary_account_cleaned')
    Path('/var/lib/libflow/deployment-checks.json').write_text(json.dumps(checks, ensure_ascii=False, indent=2))

print('LIVE_CHECKS_OK', flush=True)
