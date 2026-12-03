import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path


SCRIPT = Path(__file__).resolve().parents[1] / "scripts" / "compare_kotlin_api.py"


def write_dump(root: Path, relative_path: str, contents: str) -> None:
    path = root / relative_path
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(contents, encoding="utf-8")


class CompareKotlinApiCliTest(unittest.TestCase):
    def test_help_is_available(self):
        result = subprocess.run(
            [sys.executable, str(SCRIPT), "--help"],
            check=False,
            capture_output=True,
            text=True,
        )

        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("--abi-root", result.stdout)
        self.assertIn("--main-root", result.stdout)

    def test_json_diff_qualifies_members_and_excludes_smoke_harness(self):
        with tempfile.TemporaryDirectory() as temp:
            temp_path = Path(temp)
            abi_root = temp_path / "abi"
            main_root = temp_path / "main"

            write_dump(
                abi_root,
                "build/kotlin/abi/TPipe.api",
                """public final class sample/Foo : java/lang/Object {
\tpublic final fun kept ()V
\tpublic final fun branchOnly ()V
}
""",
            )
            write_dump(
                main_root,
                "build/kotlin/abi/TPipe.api",
                """public final class sample/Foo : sample/Base {
\tpublic final fun kept ()V
\tpublic final fun mainOnly (Ljava/lang/String;)V
\tpublic static synthetic fun mainOnly$default (Lsample/Foo;Ljava/lang/String;ILjava/lang/Object;)V
}

public final class sample/Bar {
\tpublic final fun value ()I
}
""",
            )
            write_dump(
                main_root,
                "TPipe-AgentCore/build/kotlin/abi/TPipe-AgentCore.api",
                """public abstract interface class sample/agent/AgentApi : java/lang/Object {
\tpublic abstract fun invoke ()V
}
""",
            )
            write_dump(
                main_root,
                ".worktrees/other-checkout/TPipe-AgentCore/build/kotlin/abi/TPipe-AgentCore.api",
                """public abstract interface class sample/agent/AgentApi : java/lang/Object {
\tpublic abstract fun unrelatedWorktreeOnly ()V
}
""",
            )
            write_dump(
                main_root,
                "agentcore-live-smoke/build/kotlin/abi/agentcore-live-smoke.api",
                """public final class sample/live/SmokeOnly {
\tpublic final fun run ()V
}
""",
            )

            result = subprocess.run(
                [
                    sys.executable,
                    str(SCRIPT),
                    "--abi-root",
                    str(abi_root),
                    "--main-root",
                    str(main_root),
                    "--format",
                    "json",
                ],
                check=False,
                capture_output=True,
                text=True,
            )

        self.assertEqual(result.returncode, 0, result.stderr)
        report = json.loads(result.stdout)
        modules = {row["module"]: row for row in report["modules"]}

        core = modules["core"]
        self.assertEqual(core["main_only_types"], ["sample/Bar"])
        self.assertEqual(core["changed_type_declarations"], ["sample/Foo"])
        self.assertEqual(core["main_only_member_count"], 2)
        self.assertEqual(core["main_only_non_synthetic_member_count"], 2)
        self.assertEqual(core["main_only_static_synthetic_count"], 1)
        self.assertEqual(core["branch_only_member_count"], 1)

        agent_core = modules["TPipe-AgentCore"]
        self.assertEqual(agent_core["main_only_types"], ["sample/agent/AgentApi"])
        self.assertEqual(agent_core["main_only_member_count"], 1)
        self.assertNotIn("agentcore-live-smoke", modules)


if __name__ == "__main__":
    unittest.main()
