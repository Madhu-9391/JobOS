import importlib.util, io, pathlib, tarfile, tempfile, unittest
spec=importlib.util.spec_from_file_location('snapshot',pathlib.Path(__file__).resolve().parents[1]/'snapshot-validate.py')
module=importlib.util.module_from_spec(spec);spec.loader.exec_module(module)
class SnapshotTests(unittest.TestCase):
    def archive(self,name,kind=tarfile.REGTYPE):
        with tempfile.TemporaryDirectory() as tmp:
            path=pathlib.Path(tmp)/'archive.tar.gz'
            with tarfile.open(path,'w:gz') as archive:
                info=tarfile.TarInfo(name);info.type=kind
                archive.addfile(info,io.BytesIO(b''))
            module.validate(path)
    def test_regular_file(self): self.archive('./bucket/object')
    def test_parent_escape(self):
        with self.assertRaises(ValueError): self.archive('../secret')
    def test_absolute(self):
        with self.assertRaises(ValueError): self.archive('/etc/passwd')
    def test_symlink(self):
        with self.assertRaises(ValueError): self.archive('link',tarfile.SYMTYPE)
    def test_hardlink(self):
        with self.assertRaises(ValueError): self.archive('link',tarfile.LNKTYPE)
