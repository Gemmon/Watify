"""Domain rules: pure Python, no I/O, no web or database imports (#40).

CI requires 80% coverage of this package from the unit tests. Code that needs FastAPI,
SQLAlchemy or boto3 belongs next to its adapter, not here.
"""

__all__: list[str] = []
