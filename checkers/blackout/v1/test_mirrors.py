"""Fault injection: a successful write response must not hide a stale read."""

import unittest
from unittest.mock import patch

from client import Client
from gornilo import Verdict as Failure


class MirrorTests(unittest.TestCase):
    def test_put_rejects_stale_read(self):
        with Client("http://localhost:1") as client:
            with (
                patch.object(client, "request", return_value={"id": "a", "version": 2}),
                patch.object(client, "get", return_value={"id": "a", "version": 1}),
            ):
                with self.assertRaises(Failure) as caught:
                    client.put("/api/assets/a", {"version": 1})
                self.assertEqual(caught.exception._code, 103)

    def test_membership_put_rejects_stale_permissions(self):
        with Client("http://localhost:1") as client:
            with (
                patch.object(client, "request", return_value={"id": "a", "roles": ["engineer"]}),
                patch.object(client, "items", return_value=[{"id": "a", "roles": ["org_admin"]}]),
            ):
                with self.assertRaises(Failure) as caught:
                    client.put("/api/members/a", {"roles": ["engineer"]})
                self.assertEqual(caught.exception._code, 103)

    def test_rejected_put_does_not_expect_a_new_version(self):
        with Client("http://localhost:1") as client:
            with (
                patch.object(client, "request", return_value={"error": {"code": "conflict"}}),
                patch.object(client, "get") as get,
            ):
                client.put("/api/assets/a", {"version": 1}, expected=(409,))
                get.assert_not_called()


if __name__ == "__main__":
    unittest.main()
