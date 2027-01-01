from unittest import TestCase

from minecraft import plan


class ProjectPlanTest(TestCase):
    rows = [("1.20.1/fabric", "1.20.1 recode", "17", "loader", "player"),
            ("1.20.1/forge", "1.20.1 recode", "17", "forge", "player"),
            ("1.7.10/client", "1.7.10-lwjgl3ify", "17", "legacy", "player")]

    def test_exact_pair_only(self):
        self.assertEqual(plan(self.rows, "1.20.1/forge", "build"), {"1.20.1 recode": [":forge:build"]})
        with self.assertRaises(ValueError):
            plan(self.rows, "1.20.1/neoforge", "build")

    def test_matrix_groups_loaders_and_never_collects_dist(self):
        self.assertEqual(plan(self.rows, "all", "build"), {
            "1.20.1 recode": [":fabric:build", ":forge:build"],
            "1.7.10-lwjgl3ify": [":client:build"],
        })
        self.assertEqual(plan(self.rows, "all", "test"), {
            "1.20.1 recode": [":fabric:test"],
            "1.7.10-lwjgl3ify": [":client:test"],
        })
