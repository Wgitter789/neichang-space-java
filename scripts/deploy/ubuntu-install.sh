#!/usr/bin/env bash
# First installation only. Run: sudo bash ubuntu-install.sh /path/to/bundle
set -Eeuo pipefail
umask 077
bundle=$(realpath "${1:?Pass the extracted deployment bundle directory}")
[[ $EUID -eq 0 ]] || { echo 'Run with sudo.' >&2; exit 1; }
for item in app.jar database.sql java.env ai.env; do
  [[ -s "$bundle/$item" ]] || { echo "Missing $item" >&2; exit 1; }
done
if [[ -e /etc/libflow/installed ]]; then
  echo 'Libflow is already installed; use a reviewed update procedure.' >&2
  exit 1
fi
id libflow >/dev/null 2>&1 || useradd --system --home-dir /var/lib/libflow --shell /usr/sbin/nologin libflow
install -d -m 0755 /opt/libflow /opt/libflow/ai-service
install -d -m 0700 /etc/libflow /var/backups/libflow
install -d -o libflow -g libflow -m 0750 /var/lib/libflow

# This server has 2GB RAM. Keep the database and application listeners private.
cat > /etc/mysql/mysql.conf.d/90-libflow.cnf <<'MYSQL'
[mysqld]
bind-address = 127.0.0.1
mysqlx-bind-address = 127.0.0.1
max_connections = 32
innodb_buffer_pool_size = 128M
innodb_redo_log_capacity = 64M
performance_schema = OFF
table_open_cache = 256
tmp_table_size = 8M
max_heap_table_size = 8M
MYSQL
systemctl enable mysql
systemctl restart mysql

# Never overwrite an existing non-empty application database.
existing=$(mysql -NBe "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='neichang_space_java'")
if [[ "$existing" != 0 && ! -e /var/lib/libflow/database-imported ]]; then
  echo 'Refusing to import over a non-empty database.' >&2
  exit 1
fi
if [[ ! -f /etc/libflow/java.env ]]; then
  db_password=$(openssl rand -hex 24)
  install -m 0600 "$bundle/java.env" /etc/libflow/java.env
  printf '\nDB_PASSWORD=%s\n' "$db_password" >> /etc/libflow/java.env
  mysql <<SQL
CREATE DATABASE IF NOT EXISTS neichang_space_java CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_as_cs;
CREATE USER IF NOT EXISTS 'libflow'@'localhost' IDENTIFIED BY '$db_password';
GRANT ALL PRIVILEGES ON neichang_space_java.* TO 'libflow'@'localhost';
SQL
  unset db_password
fi
if [[ ! -e /var/lib/libflow/database-imported ]]; then
  mysql --default-character-set=utf8mb4 neichang_space_java < "$bundle/database.sql"
  touch /var/lib/libflow/database-imported
fi
install -m 0600 "$bundle/ai.env" /etc/libflow/ai.env
install -m 0644 "$bundle/app.jar" /opt/libflow/app.jar
for module in app.py operations.py retrieval.py install_model.py; do
  install -m 0644 "$bundle/ai-service/$module" "/opt/libflow/ai-service/$module"
done
install -d -o libflow -g libflow -m 0750 /var/lib/libflow/vectors
LIBFLOW_BGE_DIR=/opt/libflow/bge python3 /opt/libflow/ai-service/install_model.py
chmod 0755 /opt/libflow/bge
chmod 0644 /opt/libflow/bge/model_quantized.onnx /opt/libflow/bge/tokenizer.json
install -m 0644 "$bundle/ai-service/requirements-lock.txt" /opt/libflow/ai-service/requirements-lock.txt
python3 -m venv /opt/libflow/ai-venv
/opt/libflow/ai-venv/bin/python -m pip install --disable-pip-version-check -r /opt/libflow/ai-service/requirements-lock.txt
chmod -R a+rX /opt/libflow/ai-venv

cat > /etc/systemd/system/libflow.service <<'SERVICE'
[Unit]
Description=Libflow library and learning space
After=network-online.target mysql.service
Wants=network-online.target
Requires=mysql.service
[Service]
Type=simple
User=libflow
Group=libflow
WorkingDirectory=/var/lib/libflow
EnvironmentFile=/etc/libflow/java.env
ExecStart=/usr/bin/java -Xms96m -Xmx320m -XX:MaxMetaspaceSize=192m -XX:ReservedCodeCacheSize=64m -XX:+UseSerialGC -jar /opt/libflow/app.jar
Restart=on-failure
RestartSec=10
TimeoutStopSec=45
MemoryHigh=640M
MemoryMax=768M
UMask=0077
NoNewPrivileges=true
PrivateTmp=true
ProtectSystem=strict
ProtectHome=true
ReadWritePaths=/var/lib/libflow
SyslogIdentifier=libflow
[Install]
WantedBy=multi-user.target
SERVICE
cat > /etc/systemd/system/libflow-ai.service <<'SERVICE'
[Unit]
Description=Libflow AI service
After=network-online.target
Wants=network-online.target
[Service]
Type=simple
User=libflow
Group=libflow
WorkingDirectory=/opt/libflow/ai-service
EnvironmentFile=/etc/libflow/ai.env
Environment=LIBFLOW_BGE_DIR=/opt/libflow/bge
Environment=LIBFLOW_VECTOR_DB=/var/lib/libflow/vectors/catalog.db
ReadWritePaths=/var/lib/libflow/vectors
ExecStart=/opt/libflow/ai-venv/bin/python -m uvicorn app:app --host 127.0.0.1 --port 8091 --workers 1 --no-access-log
Restart=on-failure
RestartSec=10
MemoryHigh=224M
MemoryMax=320M
UMask=0077
NoNewPrivileges=true
PrivateTmp=true
ProtectSystem=strict
ProtectHome=true
SyslogIdentifier=libflow-ai
[Install]
WantedBy=multi-user.target
SERVICE

cat > /usr/local/sbin/libflow-backup <<'BACKUP'
#!/usr/bin/env bash
set -Eeuo pipefail
umask 077
destination=/var/backups/libflow
mkdir -p "$destination"
stamp=$(date -u +%Y%m%dT%H%M%SZ)
mysqldump --single-transaction --no-tablespaces --set-gtid-purged=OFF --hex-blob neichang_space_java | gzip > "$destination/database-$stamp.sql.gz.part"
mv "$destination/database-$stamp.sql.gz.part" "$destination/database-$stamp.sql.gz"
find "$destination" -maxdepth 1 -type f -name 'database-*.sql.gz' -mtime +14 -delete
BACKUP
chmod 0700 /usr/local/sbin/libflow-backup
cat > /etc/systemd/system/libflow-backup.service <<'SERVICE'
[Unit]
Description=Back up Libflow database
[Service]
Type=oneshot
ExecStart=/usr/local/sbin/libflow-backup
UMask=0077
SERVICE
cat > /etc/systemd/system/libflow-backup.timer <<'TIMER'
[Unit]
Description=Daily Libflow database backup
[Timer]
OnCalendar=*-*-* 19:00:00 UTC
Persistent=true
RandomizedDelaySec=300
[Install]
WantedBy=timers.target
TIMER
systemctl daemon-reload
systemctl enable --now libflow libflow-ai libflow-backup.timer
/usr/local/sbin/libflow-backup
for attempt in $(seq 1 60); do
  if curl --silent --fail http://127.0.0.1:8080/api/config > /tmp/libflow-config.json; then
    touch /etc/libflow/installed
    echo 'LIBFLOW_INSTALL_OK'
    mysql -NBe "SELECT 'users',COUNT(*) FROM neichang_space_java.users UNION ALL SELECT 'books',COUNT(*) FROM neichang_space_java.library_books UNION ALL SELECT 'copies',COUNT(*) FROM neichang_space_java.library_copies UNION ALL SELECT 'bookings',COUNT(*) FROM neichang_space_java.bookings UNION ALL SELECT 'loans',COUNT(*) FROM neichang_space_java.library_loans UNION ALL SELECT 'forum_posts',COUNT(*) FROM neichang_space_java.forum_posts;"
    exit 0
  fi
  sleep 2
done
echo 'Application startup failed. Inspect journalctl -u libflow.' >&2
exit 1
