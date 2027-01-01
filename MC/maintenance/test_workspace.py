from unittest import TestCase

from workspace import category, worktrees


class WorkspaceTest(TestCase):
    def test_worktree_paths_and_flags_do_not_leak_to_the_next_record(self):
        records = list(worktrees(["worktree D:/a repo", "HEAD abc", "detached", "locked reason", "",
                                  "worktree D:/next", "prunable gone", ""]))
        self.assertEqual(records, [
            {"worktree": "D:/a repo", "HEAD": "abc", "detached": True, "locked": True},
            {"worktree": "D:/next", "prunable": True},
        ])

    def test_unknown_and_sensitive_folders_have_no_cleanup_policy(self):
        self.assertEqual(category(".scratch", set()), "preserve")
        self.assertEqual(category("MuoniumPlayer", set()), "user-data")
        self.assertEqual(category("my-build", set()), "local-review")
        self.assertEqual(category("example tree", {"example tree"}), "minecraft")
