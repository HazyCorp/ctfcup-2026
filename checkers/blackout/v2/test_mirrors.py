"""Fault injection: a successful write response must not hide a stale read."""

import unittest
from unittest.mock import patch

from client import Client
from outcomes import Failure


class MirrorTests(unittest.TestCase):
    def test_restoration_action_rejects_stale_read(self):
        from scenarios.restoration_data import Restoration

        with Client("http://localhost:1") as client:
            restoration = Restoration.__new__(Restoration)
            restoration.owner = client
            with (
                patch.object(client, "request", return_value={"id": "a", "status": "approved"}),
                patch.object(client, "get", return_value={"id": "a", "status": "submitted"}),
            ):
                with self.assertRaises(Failure) as caught:
                    restoration.mutate("/plans/a/actions", {"action": "approve", "version": 1})
                self.assertEqual(caught.exception.code, 103)

    def test_compact_readback_still_checks_every_mutation_field(self):
        from scenarios.restoration_data import Restoration

        expected = {"id": "a", "version": 3, "status": "approved",
                    "tasks": [{"id": "t", "title": "Repair"}], "approvals": [{"id": "p"}]}
        with Client("http://localhost:1") as client:
            restoration = Restoration.__new__(Restoration)
            restoration.owner = client
            for field in expected:
                with (
                    self.subTest(field=field),
                    patch.object(client, "request", return_value=expected),
                    patch.object(client, "get", return_value={k: v for k, v in expected.items() if k != field}) as get,
                ):
                    with self.assertRaises(Failure):
                        restoration.mutate("/plans/a/actions", {"action": "approve", "version": 2})
                    get.assert_called_once_with("/api/restoration/plans/a", params={"view": "compact"})

    def test_put_rejects_stale_read(self):
        with Client("http://localhost:1") as client:
            with (
                patch.object(client, "request", return_value={"id": "a", "version": 2}),
                patch.object(client, "get", return_value={"id": "a", "version": 1}),
            ):
                with self.assertRaises(Failure) as caught:
                    client.put("/api/assets/a", {"version": 1})
                self.assertEqual(caught.exception.code, 103)

    def test_membership_put_rejects_stale_permissions(self):
        with Client("http://localhost:1") as client:
            with (
                patch.object(client, "request", return_value={"id": "a", "roles": ["engineer"]}),
                patch.object(client, "items", return_value=[{"id": "a", "roles": ["org_admin"]}]),
            ):
                with self.assertRaises(Failure) as caught:
                    client.put("/api/members/a", {"roles": ["engineer"]})
                self.assertEqual(caught.exception.code, 103)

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
