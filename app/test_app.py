from app import app


def test_health():
    res = app.test_client().get("/health")
    assert res.status_code == 200
    assert res.get_json()["status"] == "healthy"


def test_ready():
    res = app.test_client().get("/ready")
    assert res.status_code == 200
    assert res.get_json()["status"] == "ready"
