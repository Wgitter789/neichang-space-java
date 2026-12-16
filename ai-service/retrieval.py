"""Content-addressed, local BGE index and character/word BM25 for Chinese catalogues."""
import hashlib
import math
import os
import re
import sqlite3
import threading
from collections import Counter
from functools import lru_cache
from pathlib import Path

import numpy as np

ROOT = Path(__file__).resolve().parent.parent / ".local"
MODEL = Path(os.getenv("LIBFLOW_BGE_DIR", str(ROOT / "bge")))
INDEX = Path(os.getenv("LIBFLOW_VECTOR_DB", str(ROOT / "libflow-vectors.db")))
LOCK = threading.Lock()


@lru_cache(maxsize=1)
def encoder():
    if not (MODEL / "model_quantized.onnx").is_file():
        raise FileNotFoundError("Run install_model.py to enable vector retrieval")
    from tokenizers import Tokenizer
    import onnxruntime as ort
    tokenizer = Tokenizer.from_file(str(MODEL / "tokenizer.json"))
    tokenizer.enable_truncation(max_length=384)
    tokenizer.enable_padding()
    options = ort.SessionOptions()
    options.intra_op_num_threads = 2
    graph = MODEL / "model_quantized.onnx"
    session = ort.InferenceSession(str(graph), options, providers=["CPUExecutionProvider"])
    version = hashlib.sha256(graph.read_bytes() + (MODEL / "tokenizer.json").read_bytes()).hexdigest()
    return tokenizer, session, version


def encode(texts):
    tokenizer, model, _ = encoder()
    vectors = []
    for i in range(0, len(texts), 8):
        batch = tokenizer.encode_batch(texts[i:i+8])
        inputs = {key: np.asarray([getattr(row, attr) for row in batch], dtype=np.int64)
                  for key, attr in (("input_ids", "ids"), ("attention_mask", "attention_mask"),
                                    ("token_type_ids", "type_ids"))}
        cls = model.run(None, inputs)[0][:, 0, :]
        vectors.extend(cls / np.maximum(np.linalg.norm(cls, axis=1, keepdims=True), 1e-9))
    return vectors


def index_documents(docs):
    # Snapshots define membership. Obsolete vectors can never introduce an archived book.
    with LOCK:
        version = encoder()[2]
        keys = [hashlib.sha256((version + doc).encode()).hexdigest() for doc in docs]
        INDEX.parent.mkdir(parents=True, exist_ok=True)
        db = sqlite3.connect(INDEX)
        try:
            with db:
                db.execute("CREATE TABLE IF NOT EXISTS vectors (id TEXT PRIMARY KEY, data BLOB, used INTEGER)")
                cached = {}
                for key in set(keys):
                    row = db.execute("SELECT data FROM vectors WHERE id=?", (key,)).fetchone()
                    if row:
                        cached[key] = np.frombuffer(row[0], dtype=np.float32)
                missing = {k: d for k, d in zip(keys, docs) if k not in cached}
                for key, vector in zip(missing, encode(list(missing.values()))):
                    cached[key] = vector
                    db.execute("INSERT OR REPLACE INTO vectors VALUES(?,?,unixepoch())", (key, vector.tobytes()))
                db.executemany("UPDATE vectors SET used=unixepoch() WHERE id=? AND used<unixepoch()-86400",
                               [(key,) for key in set(keys)])
                db.execute("DELETE FROM vectors WHERE used<unixepoch()-604800")
                return np.stack([cached[key] for key in keys])
        finally:
            db.close()


def tokens(text):
    for word in re.findall(r"[a-z0-9+#.]+|[\u3400-\u9fff]+", text.lower()):
        if word[0].isascii() or len(word) == 1:
            yield word
        else:
            yield from (word[i:i+2] for i in range(len(word)-1))


def bm25(docs, query):
    rows = [Counter(tokens(doc)) for doc in docs]
    mean = sum(sum(row.values()) for row in rows) / len(rows) or 1
    scores = np.zeros(len(rows))
    for term in set(tokens(query)):
        freq = sum(term in row for row in rows)
        weight = math.log(1 + (len(rows) - freq + .5) / (freq + .5))
        for i, row in enumerate(rows):
            tf = row[term]
            scores[i] += weight * tf * 2.5 / (tf + 1.5 * (.25 + .75 * sum(row.values()) / mean))
    return scores


def hybrid(docs, queries, limit):
    if not docs:
        return [], False
    lexical = bm25(docs, " ".join(queries))
    try:
        matrix = index_documents(docs)
        vectors = encode(["为这个句子生成表示以用于检索相关文章：" + q for q in queries])
        semantic = (matrix @ np.stack(vectors).T).max(axis=1)
    except (OSError, sqlite3.Error, ImportError, RuntimeError, ValueError):
        semantic = None
    scores = Counter()
    for channel in (lexical, semantic):
        if channel is None:
            continue
        for rank, idx in enumerate(np.argsort(-channel, kind="stable"), 1):
            if channel[idx] > 0:
                scores[int(idx)] += 1 / (60 + rank)
    return [i for i, _ in scores.most_common(limit)], semantic is not None


def document(book):
    return " ".join([book["title"], book["author"], book["category"],
                     *book["tags"], book.get("summary") or ""])


def retrieve(request, query, retry):
    books = []
    for book in request["catalog"]:
        if query["availableOnly"] and not book["available"]:
            continue
        if query["excludeBorrowed"] and book["borrowed"]:
            continue
        text = document(book).lower()
        if any(tag.lower() in text for tag in query["negativeTags"]):
            continue
        books.append(book)
    terms = [query["text"], *query["searchQueries"], *query["positiveTags"]]
    if retry:
        terms = terms[1:] or terms
    # A wider second pass allows the ranker to inspect the full small catalogue.
    indices, dense = hybrid([document(b) for b in books], terms, 36 if retry else 14)
    return [books[i] for i in indices], dense
