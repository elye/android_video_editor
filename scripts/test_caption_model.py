import importlib.util
from pathlib import Path
import tempfile
import unittest
import zipfile

spec = importlib.util.spec_from_file_location("model", Path(__file__).with_name("prepare_caption_model.py"))
model = importlib.util.module_from_spec(spec)
spec.loader.exec_module(model)


class ModelPackagingTest(unittest.TestCase):
    def run_archive(self, names):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            archive = root / "fixture.zip"
            with zipfile.ZipFile(archive, "w") as output:
                for name in names:
                    output.writestr(name, b"fixture")
            destination = root / "output"
            destination.mkdir()
            return model.extract(archive, destination)

    def test_expected_structure_is_manifested(self):
        entries = self.run_archive([f"{model.MODEL_ID}/{name}" for name in model.REQUIRED])
        self.assertEqual({entry["path"] for entry in entries}, model.REQUIRED)
        self.assertTrue(all(len(entry["sha256"]) == 64 for entry in entries))

    def test_parent_traversal_rejected(self):
        with self.assertRaises(ValueError):
            self.run_archive([f"{model.MODEL_ID}/../outside"])

    def test_absolute_path_rejected(self):
        with self.assertRaises(ValueError):
            self.run_archive(["/tmp/outside"])

    def test_missing_weights_rejected(self):
        with self.assertRaises(ValueError):
            self.run_archive([f"{model.MODEL_ID}/README"])

    def test_duplicate_files_rejected(self):
        with self.assertRaises(ValueError):
            self.run_archive([f"{model.MODEL_ID}/README"] * 2)


if __name__ == "__main__":
    unittest.main()
