"""/readyz against a real Postgres (the unit tests cover the unreachable case)."""

import os

from tests.conftest import make_client, make_settings
from tests.database import needs_database
from watify.api import create_app


@needs_database
def test_readyz_against_a_real_database() -> None:
    app = create_app(make_settings(database_url=os.environ["TEST_DATABASE_URL"]))
    with make_client(app) as client:
        response = client.get("/readyz")

    assert response.status_code == 200
