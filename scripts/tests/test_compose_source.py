import importlib.util, pathlib, tempfile, unittest
root=pathlib.Path(__file__).resolve().parents[2]
spec=importlib.util.spec_from_file_location('compose',root/'scripts/check-compose-source.py')
compose=importlib.util.module_from_spec(spec);spec.loader.exec_module(compose)
class ComposeSourceTests(unittest.TestCase):
    def test_real_overlay(self): compose.validate(root)
    def test_duplicate_service_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            f=pathlib.Path(tmp)/'compose.yml';f.write_text('services:\n  core-api: {}\n  core-api: {}\n')
            with self.assertRaisesRegex(ValueError,'duplicate key'): compose.load(f)
    def test_duplicate_nested_ports_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            f=pathlib.Path(tmp)/'compose.yml';f.write_text('services:\n  caddy:\n    ports: ["80:80"]\n    ports: !reset []\n')
            with self.assertRaisesRegex(ValueError,'duplicate key'): compose.load(f)
if __name__=='__main__': unittest.main()
