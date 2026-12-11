import importlib.util, json, pathlib, tempfile, unittest
spec=importlib.util.spec_from_file_location('evidence',pathlib.Path(__file__).resolve().parents[1]/'release-evidence.py')
evidence=importlib.util.module_from_spec(spec);spec.loader.exec_module(evidence)
class EvidenceTests(unittest.TestCase):
    def setUp(self):
        self.temp=tempfile.TemporaryDirectory();self.addCleanup(self.temp.cleanup);self.root=pathlib.Path(self.temp.name)
        for d in evidence.SOURCE_DIRS: (self.root/d).mkdir(parents=True)
        for name in evidence.ROOT_FILES: (self.root/name).write_text('example')
        self.source=self.root/'backend'/'source.java';self.source.write_text('class A {}')
        (self.root/'verification').mkdir()
    def record(self):
        (self.root/evidence.RECEIPT).write_text(json.dumps({'schema':1,'integration':'passed','sourceSha256':evidence.digest(self.root)}))
    def test_missing(self):
        with self.assertRaises(ValueError): evidence.check(self.root)
    def test_matching(self): self.record();evidence.check(self.root)
    def test_changed_source(self):
        self.record();self.source.write_text('class B {}')
        with self.assertRaises(ValueError): evidence.check(self.root)
    def test_generated_files_excluded(self):
        self.record();(self.root/'frontend'/'dist').mkdir();(self.root/'frontend'/'dist'/'bundle.js').write_text('generated');evidence.check(self.root)
