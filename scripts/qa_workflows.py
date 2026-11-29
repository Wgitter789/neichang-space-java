"""Real HTTP acceptance with six concurrent authenticated accounts, isolated DB only.

Direct SQL is restricted to a verified QA database for clock-boundary fixtures
and assertions. No production connection or provider credentials are accepted.
"""
import argparse
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta, timezone
import json
import os
from pathlib import Path
import subprocess
import threading
import time
import uuid

import httpx

ZONE = timezone(timedelta(hours=8))
MYSQL = 'C:/Program Files/MySQL/MySQL Server 8.0/bin/mysql.exe'


def sql(statement):
    assert os.environ.get('QA_DB_NAME') == 'neichang_space_qa'
    assert os.environ.get('QA_DB_PORT') == '3307'
    command = [MYSQL, '--protocol=TCP', '--host=127.0.0.1', '--port=3307',
               '--user=' + os.environ['QA_DB_USER'], '--database=neichang_space_qa',
               '--default-character-set=utf8mb4', '--batch', '--raw', '--skip-column-names']
    result = subprocess.run(command, input=statement, encoding='utf-8', capture_output=True, check=False)
    if result.returncode:
        raise AssertionError('QA SQL failed (details withheld; query contains only test fixtures)')
    return result.stdout.strip()


def quoted(value):
    return "'" + str(value).replace('\\', '\\\\').replace("'", "''") + "'"


def require(value, message):
    if not value:
        raise AssertionError(message)


def main(live, report):
    require(sql('SELECT CONCAT(DATABASE(),\':\',@@port)') == 'neichang_space_qa:3307', 'QA database guard failed')
    # Retain failed-run evidence, but release its fixtures before a fresh run.
    sql("UPDATE opening_events SET disabled_at=CAST(UNIX_TIMESTAMP(CURRENT_TIMESTAMP(3))*1000 AS UNSIGNED) WHERE reason LIKE 'QA%' AND disabled_at IS NULL;"
        "UPDATE bookings SET status='cancelled' WHERE status IN ('booked','checked_in') AND user_id IN (SELECT id FROM users WHERE account LIKE 'qa-%@example.test');"
        "UPDATE library_books SET archived=1 WHERE title LIKE 'QA-%';")
    run = uuid.uuid4().hex[:8]
    account_path = Path('.local/qa/accounts.json')
    previous_accounts = json.loads(account_path.read_text(encoding='utf-8')) if account_path.exists() else {}
    checks, users, requests, fixtures = [], {}, [], {'run': run, 'bookIds': [], 'bookingIds': []}
    client = httpx.Client(base_url='http://127.0.0.1:8082', timeout=95, trust_env=False)

    def call(role, path, body=None, status=200, key=False):
        headers = {'Authorization': 'Bearer ' + users[role]['token']} if role else {}
        if key:
            headers['Idempotency-Key'] = key if isinstance(key, str) else str(uuid.uuid4())
        response = (client.get('/api/' + path, headers=headers) if body is None
                    else client.post('/api/' + path, json=body, headers=headers))
        envelope = response.json()
        requests.append({'role': role or 'anonymous', 'method': 'GET' if body is None else 'POST',
                         'path': path, 'status': response.status_code, 'traceId': envelope.get('traceId')})
        if status is not None:
            require(response.status_code == status, f'{role or "anonymous"} {path}: expected {status}, received {response.status_code}')
        return envelope.get('data') if status is not None else response

    def passed(name, detail=''):
        checks.append({'case': name, 'status': 'passed', 'detail': detail})
        print('PASS', name, flush=True)

    def save():
        payload = {'environment': '127.0.0.1:8082 -> QA MySQL 3307/neichang_space_qa',
                   'run': run, 'liveModel': live, 'checks': checks,
                   'requests': requests,
                   'accounts': [{k: v for k, v in u.items() if k not in ('token', 'password')} for u in users.values()],
                   'fixtures': fixtures, 'generatedAt': datetime.now(ZONE).isoformat()}
        Path(report).write_text(json.dumps(payload, ensure_ascii=False, indent=2), encoding='utf-8')
        Path('.local/qa/accounts.json').write_text(json.dumps({k: {key: value for key, value in u.items() if key != 'token'} for k, u in users.items()}, ensure_ascii=False, indent=2), encoding='utf-8')

    def reserve(role, resource, start='10:17', end='11:17', status=201, request_key=None):
        body = {'resourceId': resource, 'date': day, 'start': start, 'end': end,
                'people': 2 if '-r' in resource else 1, 'requestKey': request_key or str(uuid.uuid4())}
        result = call(role, 'bookings', body, status)
        if status == 201:
            fixtures['bookingIds'].append(result['id'])
        return result

    def fixture(role, resource, start_offset, end_offset, status='booked', checkin=False):
        now = int(time.time()*1000)
        identity = 'qa-' + run + '-' + uuid.uuid4().hex
        a, b = now + start_offset*60000, now + end_offset*60000
        sql(f'INSERT INTO bookings(id,resource_id,user_id,start_at,end_at,planned_end_at,people,status,created_at) VALUES({quoted(identity)},{quoted(resource)},{users[role]["id"]},{a},{b},{b},1,{quoted(status)},{now});')
        if checkin:
            sql(f'INSERT INTO booking_checkins(booking_id,checked_at,source) VALUES({quoted(identity)},{a},\'seat_qr\');')
        fixtures['bookingIds'].append(identity)
        return identity

    def stats(role='analyst'):
        return call(role, 'ai/admin/statistics', {'domain': 'book', 'startTime': today + 'T00:00:00+08:00',
                                                 'endTime': datetime.now(ZONE).isoformat(), 'comparison': False})

    def borrow_count(result):
        return next(metric['value'] for metric in result['metrics'] if metric['id'] == 'book.borrowCount')

    try:
        admin_password = os.environ.get('DEMO_ADMIN_PASSWORD') or previous_accounts.get('admin', {}).get('password')
        require(admin_password, 'Set DEMO_ADMIN_PASSWORD for the isolated QA administrator.')
        admin = call(None, 'login', {'account': 'admin', 'password': admin_password})
        users['admin'] = {'id': admin['id'], 'account': 'admin', 'name': admin['name'], 'password': admin_password, 'token': admin['accessToken'], 'permissions': list(admin['permissions'])}
        for role, name in [('a', '测试读者A'), ('b', '测试读者B'), ('space', '测试空间工作人员'), ('library', '测试馆藏工作人员'), ('analyst', '测试统计工作人员')]:
            account = previous_accounts.get(role, {}).get('account', f'qa-{role}-{run}@example.test')
            if role in previous_accounts:
                registered = call(None, 'login', {'account': account, 'password': 'Qa2026!Flow'})
            else:
                challenge = call(None, 'auth/send-code', {'contact': account, 'purpose': 'register'}, 202)
                registered = call(None, 'register', {'contact': account, 'challengeId': challenge['challengeId'], 'code': challenge['demoCode'], 'name': name,
                                                    'password': 'Qa2026!Flow', 'confirmPassword': 'Qa2026!Flow'}, 201)
            users[role] = {'id': registered['id'], 'account': account, 'name': name, 'password': 'Qa2026!Flow', 'token': registered['accessToken'], 'permissions': []}
        for role, permission in [('space', 'space.manage'), ('library', 'library.manage'), ('analyst', 'reports.view')]:
            call('admin', f'space/staff/{users[role]["id"]}/permissions', {'permissions': [permission]}, key=True)
            users[role]['permissions'] = [permission]
        passed('six_accounts_registration_and_scoped_permissions')
        save()
        config = call(None, 'config');day = config['suggestedDate'];today = config['today']
        capability = [('admin/bookings', {'admin', 'space'}, None), ('admin/books', {'admin', 'library'}, None),
                      ('admin/forum-reports', {'admin'}, None), ('space/tickets?staff=true', {'admin'}, None),
                      ('space/staff', {'admin'}, None), ('ai/admin/statistics', {'admin', 'analyst'}, {'domain': 'book', 'days': 7})]
        for path, allowed, body in capability:
            for role in users:
                call(role, path, body, 200 if role in allowed else 403)
                passed('permission:' + role + ':' + path)
        call(None, 'ai/admin/statistics', {}, 401)
        call('a', '../internal/ai/analytics/query', {}, 401)
        passed('anonymous_and_internal_service_boundary')

        barrier = threading.Barrier(2)
        def seat_race(role):
            barrier.wait()
            response = call(role, 'bookings', {'resourceId': 'a2-s01', 'date': day, 'start': '10:17', 'end': '11:17', 'requestKey': str(uuid.uuid4())}, None)
            return role, response.status_code, response.json().get('data')
        with ThreadPoolExecutor(2) as pool:
            races = list(pool.map(seat_race, ['a', 'b']))
        require(sorted(row[1] for row in races) == [201, 409], 'Seat race must produce one winner')
        winner, _, booking = next(row for row in races if row[1] == 201)
        loser = 'b' if winner == 'a' else 'a';fixtures['bookingIds'].append(booking['id'])
        require(int(sql("SELECT COUNT(*) FROM bookings WHERE resource_id='a2-s01' AND status='booked'")) == 1, 'Duplicate booking persisted')
        reserve(winner, 'a2-s02', status=409)
        other = reserve(loser, 'a2-s02')
        move = {'resourceId': 'a2-s02', 'startTime': day+'T10:17:00+08:00', 'endTime': day+'T11:17:00+08:00'}
        call(winner, f'space/bookings/{booking["id"]}/reschedule', move, 409, key=True)
        require(sql(f'SELECT resource_id FROM bookings WHERE id={quoted(booking["id"])}') == 'a2-s01', 'Failed reschedule lost original booking')
        move['resourceId'] = 'a2-s03'
        call(winner, f'space/bookings/{booking["id"]}/reschedule', move, key=True)
        call(winner, f'bookings/{booking["id"]}/cancel', {})
        call(loser, f'bookings/{other["id"]}/cancel', {})
        passed('seat_race_own_conflict_and_atomic_reschedule')

        request_key = str(uuid.uuid4());one = reserve('a', 'a2-s04', request_key=request_key)
        repeated = reserve('a', 'a2-s04', request_key=request_key)
        require(one['id'] == repeated['id'], 'Idempotent reservation duplicated')
        call('space', 'admin/closure', {'resourceId': 'a2-s04', 'closed': True, 'reason': 'QA关闭'}, 409)
        call('space', 'admin/closure', {'resourceId': 'a2-s04', 'closed': True, 'force': True, 'reason': 'QA强制关闭'})
        reserve('b', 'a2-s04', status=409)
        call('space', 'admin/closure', {'resourceId': 'a2-s04', 'closed': False})
        restored = reserve('b', 'a2-s04');call('b', f'bookings/{restored["id"]}/cancel', {})
        require(sql(f'SELECT status FROM bookings WHERE id={quoted(one["id"])}') == 'cancelled', 'Closure did not release booking')
        require(int(sql("SELECT COUNT(*) FROM resource_closure_events WHERE resource_id='a2-s04'")) >= 2, 'Closure events missing')
        passed('idempotency_forced_closure_restore_and_events')

        calendar = {'scopeType': 'resource', 'scopeId': 'a2-s05', 'kind': 'CLOSE', 'startTime': day+'T09:00:00+08:00', 'endTime': day+'T12:00:00+08:00', 'reason': 'QA检修'}
        entry = call('space', 'space/calendar', calendar, 201, key=True)
        reserve('a', 'a2-s05', status=400)
        call('space', f'space/calendar/{entry["event"]["id"]}/disable', {}, key=True)
        reopened = reserve('a', 'a2-s05');call('a', f'bookings/{reopened["id"]}/cancel', {})
        passed('calendar_exception_and_disable_restore')

        held = reserve('a', 'a2-s06')
        waiting = call('b', 'space/space-waitlist', {'resourceId': 'a2-s06', 'startTime': day+'T10:17:00+08:00', 'endTime': day+'T11:17:00+08:00', 'autoReserve': True}, 201, key=True)
        call('a', f'bookings/{held["id"]}/cancel', {})
        reserve('a', 'a2-s06', status=409)
        for _ in range(25):
            row = next(row for row in call('b', 'space/space-waitlist') if row['id'] == waiting['id'])
            if row['status'] == 'FULFILLED':
                break
            time.sleep(1)
        require(row['status'] == 'FULFILLED', 'Space waitlist was not allocated')
        call('b', f'bookings/{row["booking_id"]}/cancel', {})
        passed('space_waitlist_priority_and_automatic_allocation')

        qr = call('space', 'admin/seat-tag', {'resourceId': 'a2-s10'})
        token = qr['href'].split('checkin/')[-1]
        current = fixture('a', 'a2-s10', -1, 59)
        call('b', 'check-in/'+token, {}, 409)
        call('a', 'check-in/'+token, {})
        call('a', 'check-in/'+token, {})
        call('a', f'space/bookings/{current}/end', {})
        require(sql(f'SELECT usage_end_source FROM bookings WHERE id={quoted(current)}') == 'USER', 'Early checkout source missing')
        before_window = fixture('a', 'a2-s10', 6, 66)
        call('a', 'check-in/'+token, {}, 409)
        call('space', f'admin/bookings/{before_window}/release', {'reason': 'QA结束时间夹具'})
        missed = fixture('a', 'a2-s11', -21, 39)
        future = fixture('b', 'a2-s12', 10, 70)
        ended = fixture('a', 'a2-s13', -61, -1, 'checked_in', True)
        call('a', 'bookings')
        require(sql(f'SELECT status FROM bookings WHERE id={quoted(missed)}') == 'missed', 'No-show not released')
        require(sql(f'SELECT status FROM bookings WHERE id={quoted(future)}') == 'booked', 'Future reservation prematurely missed')
        require(sql(f'SELECT usage_end_source FROM bookings WHERE id={quoted(ended)}') == 'SCHEDULED', 'Scheduled end not marked')
        call('space', 'admin/seat-tag', {'resourceId': 'a2-s10', 'rotate': True})
        call('a', 'check-in/'+token, status=404)
        room = fixture('a', 'a2-r1', -1, 59)
        call('a', f'bookings/{room}/check-in', {})
        call('space', f'admin/bookings/{room}/release', {'reason': 'QA管理员释放'})
        require(sql(f'SELECT usage_end_source FROM bookings WHERE id={quoted(room)}') == 'ADMIN_RELEASE', 'Admin checkout source missing')
        passed('qr_owner_time_window_rotation_early_end_and_scheduled_settlement')

        book_specs = [('历史测试', '历史与文化', ['历史', '文化']), ('小说测试', '文学与小说', ['小说', '亲情']),
                      ('恐怖测试', '文学与小说', ['小说', '恐怖']), ('编程测试', '计算机与技术', ['编程', 'Java'])]
        imported = call('library', 'space/library/imports', {'rows': [{'title': f'QA-{run}-{title}', 'author': 'QA作者'+str(i), 'category': category, 'location': 'QA测试书架', 'quantity': 1}
                         for i, (title, category, tags) in enumerate(book_specs)]}, 201, key=True)
        books = imported['bookIds'];fixtures['bookIds'] = books
        for book, spec in zip(books, book_specs):
            call('library', 'ai/admin/book-tags', {'bookId': book, 'tags': spec[2]})
        cold = call('b', 'ai/user/recommendations', {'limit': 6})
        require(cold['items'] and all(item['bookId'] in books for item in cold['items']), 'Cold start catalog invalid')
        baseline = borrow_count(stats())
        barrier = threading.Barrier(2)
        def borrow_race(role):
            barrier.wait();response = call(role, f'library/books/{books[0]}/borrow', {}, None)
            return role, response.status_code, response.json().get('data')
        with ThreadPoolExecutor(2) as pool:
            races = list(pool.map(borrow_race, ['a', 'b']))
        require(sorted(row[1] for row in races) == [201, 409], 'Last-copy race invalid')
        borrower, _, loan = next(row for row in races if row[1] == 201)
        queued = 'b' if borrower == 'a' else 'a'
        require(borrow_count(stats()) == baseline, 'Uncollected request counted as borrow')
        queue = call(queued, 'space/waitlist', {'bookId': books[0]}, 201, key=True)
        copy = json.loads(sql(f"SELECT JSON_OBJECT('id',id,'barcode',barcode) FROM library_copies WHERE book_id={books[0]}"))
        call('library', 'space/library/scan', {'barcode': copy['barcode'], 'action': 'pickup', 'readerId': users[queued]['id'], 'reason': 'QA错误读者核验'}, 403)
        call('library', 'space/library/scan', {'barcode': copy['barcode'], 'action': 'pickup', 'readerId': users[borrower]['id'], 'reason': 'QA取书核验'})
        require(borrow_count(stats()) == baseline+1, 'Actual pickup count incorrect')
        call(borrower, f'library/loans/{loan["id"]}/renew', {})
        call(borrower, f'library/loans/{loan["id"]}/renew', {}, 409)
        call(borrower, f'library/loans/{loan["id"]}/request-return', {})
        call('library', 'space/library/scan', {'barcode': copy['barcode'], 'action': 'return', 'reason': 'QA验收归还'})
        require(sql(f'SELECT status FROM library_copies WHERE id={copy["id"]}') == 'AWAITING_SHELF', 'Returned copy available before shelving')
        call('library', f'space/library/copies/{copy["id"]}/state', {'status': 'AVAILABLE', 'location': 'QA上架位置', 'reason': 'QA上架完成'})
        for _ in range(25):
            q = next(row for row in call(queued, 'space/waitlist') if row['id'] == queue['id'])
            if q['status'] == 'OFFERED':
                break
            time.sleep(1)
        require(q['status'] == 'OFFERED', 'Shelved copy did not reach queue')
        call(queued, f'space/waitlist/{queue["id"]}/cancel', {}, key=True)
        require(int(sql(f'SELECT COUNT(*) FROM library_copies WHERE book_id={books[0]} AND status=\'AVAILABLE\'')) == 1, 'Stock did not return to one')
        passed('last_copy_race_pickup_metrics_renew_return_shelve_and_waitlist')

        before = call('a', 'ai/user/preferences')
        filtered = call('a', 'ai/user/recommendations', {'positiveTags': ['小说'], 'negativeTags': ['恐怖'], 'availableOnly': True, 'limit': 6})
        require(books[2] not in [item['bookId'] for item in filtered['items']], 'Negative tag was ignored')
        require(call('a', 'ai/user/preferences') == before, 'Temporary preferences persisted')
        item = filtered['items'][0]
        feedback = {'runId': filtered['runId'], 'bookId': item['bookId'], 'action': 'favorite'}
        call('b', 'ai/user/feedback', feedback, 403)
        call('a', 'ai/user/feedback', feedback)
        feedback['action'] = 'not_interested';call('a', 'ai/user/feedback', feedback)
        again = call('a', 'ai/user/recommendations', {'limit': 12})
        require(item['bookId'] not in [row['bookId'] for row in again['items']], 'Blocked book still recommended')
        feedback['action'] = 'less_like_this';call('a', 'ai/user/feedback', feedback)
        call('a', 'ai/user/preferences', {'positiveTags': ['历史'], 'negativeTags': ['恐怖']})
        time.sleep(.01)
        call('a', 'ai/user/preferences/reset', {})
        reset = call('a', 'ai/user/preferences')
        require(not reset['positiveTags'] and not reset['negativeTags'] and reset['favorites'], 'Reset removed favorites or retained explicit preferences')
        call('a', 'ai/user/favorites', {'bookId': item['bookId'], 'selected': False})
        passed('recommendation_temporary_filter_feedback_ownership_and_profile_reset')

        post = call('a', 'forum/posts', {'category': 'study', 'title': 'QA讨论-'+run, 'body': '独立测试库的功能验证'}, 201)
        reply = call('b', f'forum/posts/{post["id"]}/reply', {'body': 'QA测试回复'}, 201)
        call('b', f'forum/posts/{post["id"]}/delete', {'reason': 'QA越权'}, 403)
        call('b', f'forum/posts/{post["id"]}/report', {'reason': 'QA举报'})
        report_id = int(sql(f'SELECT id FROM forum_reports WHERE post_id={post["id"]} ORDER BY id DESC LIMIT 1'))
        call('admin', f'admin/forum-reports/{report_id}', {'decision': 'hide', 'reason': 'QA处理'})
        feedback = call('b', 'space/forum-feedback')
        require(any(row['id'] == report_id for row in feedback['reports']), 'Reporter received no feedback')
        call('b', f'forum/replies/{reply["id"]}/delete', {'reason': 'QA作者删除'})
        call('a', f'forum/posts/{post["id"]}/delete', {'reason': 'QA作者删除'})
        call('admin', f'forum/posts/{post["id"]}/restore', {'reason': 'QA管理员恢复'})
        passed('forum_reply_report_moderation_delete_and_restore')

        ticket = call('a', 'space/tickets', {'type': 'FAULT', 'title': 'QA故障-'+run, 'body': 'QA测试说明'}, 201, key=True)
        call('b', f'space/tickets/{ticket["id"]}', status=403)
        for role, status in [('admin', 'IN_PROGRESS'), ('admin', 'WAITING_USER'), ('a', 'IN_PROGRESS'), ('admin', 'RESOLVED'), ('a', 'CLOSED')]:
            call(role, f'space/tickets/{ticket["id"]}/events', {'status': status, 'body': 'QA进度-'+status}, key=True)
        require(call('a', f'space/tickets/{ticket["id"]}')['ticket']['status'] == 'CLOSED', 'Ticket did not close')
        notifications = call('a', 'space/notifications?size=100')['list']
        require(notifications, 'No notifications generated')
        call('b', f'space/notifications/{notifications[0]["id"]}/read', {}, 403)
        call('a', f'space/notifications/{notifications[0]["id"]}/read', {})
        call('a', 'space/todos')
        passed('ticket_lifecycle_notifications_ownership_and_todos')

        fixed = stats();require(borrow_count(fixed) == baseline+1, 'Borrow count changed after return')
        if live:
            natural = call('analyst', 'ai/admin/analysis', {'question': '今天哪些图书分类实际借阅最多？', 'fallbackPlan': {'domain': 'book', 'days': 7}})
            require(natural['status'] in ['complete', 'summary_unavailable'], 'Live admin graph degraded')
            plan = {key: natural['plan'][key] for key in ['domain', 'startTime', 'endTime', 'comparison', 'spaceType', 'limit']}
            deterministic = call('analyst', 'ai/admin/statistics', plan)
            require(all(natural[key] == deterministic[key] for key in ['metrics', 'chartData', 'tableData', 'evidence']), 'AI altered deterministic statistics')
            before = call('b', 'ai/user/preferences')
            natural_recommendation = call('b', 'ai/user/recommendations', {'text': '想读小说，排除恐怖，只要当前可借的书', 'availableOnly': True})
            require(natural_recommendation['status'] == 'complete', 'Live recommendation graph degraded')
            require(books[2] not in [item['bookId'] for item in natural_recommendation['items']], 'Live negative tag ignored')
            require(call('b', 'ai/user/preferences') == before, 'Natural-language interest persisted')
            passed('live_graphs_and_exact_statistics_with_nonzero_pickups')
        call('admin', f'space/staff/{users["analyst"]["id"]}/permissions', {'permissions': []}, key=True)
        call('analyst', 'ai/admin/statistics', {'domain': 'book'}, 403)
        call('admin', f'space/staff/{users["analyst"]["id"]}/permissions', {'permissions': ['reports.view']}, key=True)
        old_token = users['b']['token'];call('b', 'logout', {})
        call('b', 'profile', status=401)
        logged_in = call(None, 'login', {'account': users['b']['account'], 'password': users['b']['password']})
        users['b']['token'] = logged_in['accessToken']
        require(users['b']['token'] != old_token, 'Login did not issue a fresh session')
        passed('permission_withdrawal_and_session_revocation')
        save()
        print(json.dumps({'status': 'passed', 'checks': len(checks), 'accounts': len(users), 'report': report}), flush=True)
    except Exception as error:
        checks.append({'case': 'execution', 'status': 'failed', 'detail': str(error)})
        save()
        raise
    finally:
        for role in users:
            try:
                call(role, 'logout', {})
            except Exception:
                pass
        client.close()


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--live', action='store_true')
    parser.add_argument('--report', required=True)
    arguments = parser.parse_args()
    main(arguments.live, arguments.report)
