import json
import importlib.util
from pathlib import Path
import unittest

spec = importlib.util.spec_from_file_location('backend_orphan', Path(__file__).resolve().parents[1] / 'check-app-backend-orphan.py')
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)

class DeferredBackendDeliveryTest(unittest.TestCase):
    def manifest(self):
        return {'version': 1, 'stage': 'JAVA_BACKEND_UI_DEFERRED', 'reason': 'Java backend first; UI follows',
                'entries': [{'app': 'c-app', 'method': 'GET', 'path': '/mp/stored-value/stores'}]}

    def validate(self, data=None, published=None, handlers=None, missing=None):
        endpoint = ('GET', '/mp/stored-value/stores')
        return module.validate_deferred(data or self.manifest(), published if published is not None else {endpoint},
                handlers if handlers is not None else {endpoint},
                missing if missing is not None else {'c-app GET /mp/stored-value/stores'})

    def test_explicit_deferred_endpoint_still_requires_real_contract_and_handler(self):
        self.assertEqual(self.validate(), {'c-app GET /mp/stored-value/stores'})
        with self.assertRaises(ValueError): self.validate(published=set())
        with self.assertRaises(ValueError): self.validate(handlers=set())

    def test_delivered_ui_entry_must_leave_staging_list(self):
        with self.assertRaises(ValueError): self.validate(missing=set())

    def test_duplicates_invalid_stage_and_wrong_app_are_rejected(self):
        data = self.manifest(); data['entries'] *= 2
        with self.assertRaises(ValueError): self.validate(data=data)
        data = self.manifest(); data['stage'] = 'IGNORE'
        with self.assertRaises(ValueError): self.validate(data=data)
        data = self.manifest(); data['entries'][0]['app'] = 'b-app'
        with self.assertRaises(ValueError): self.validate(data=data)

    def test_pricing_staging_has_real_handlers_in_its_own_contract(self):
        self.assertTrue(hasattr(module, 'read_deferred_delivery'))
        file = 'docs/api/pricing-config-biz-ui-delivery.json'
        data = json.loads((module.ROOT / file).read_text())
        missing = {f"{row['app']} {row['method']} {module.norm(row['path'])}" for row in data['entries']}
        self.assertEqual(module.read_deferred_delivery(file, 'docs/api/pricing-config.openapi.json', missing), missing)

    def test_food_support_staging_requires_actual_handlers_and_contract(self):
        file = 'docs/api/food-business-support-ui-delivery.json'
        data = json.loads((module.ROOT / file).read_text())
        missing = {f"{row['app']} {row['method']} {module.norm(row['path'])}" for row in data['entries']}
        self.assertEqual(len(missing), 6)
        self.assertEqual(module.read_deferred_delivery(file, 'docs/api/food-business-support.openapi.json', missing), missing)

    def test_extra_manifest_contract_must_be_a_docs_api_file(self):
        with self.assertRaises(ValueError): module.published_paths('../secrets.json')
        with self.assertRaises(ValueError): module.published_paths('docs/api/missing.json')
        self.assertIn(('POST', module.norm('/biz/stores/{storeNo}/mall/offline/quotes')),
                      module.published_paths('docs/api/commerce-mall-openapi.json'))

class PluginEvidenceTest(unittest.TestCase):
    def test_beauty_android_evidence_uses_real_mappings(self):
        routes = module.backend(module.ROOT / 'backend-plugins/shop-industry-beauty/beauty-web/src/main')
        self.assertIn(('GET', '/biz/x/beauty/work-order/my-tasks'), routes)
        self.assertNotIn(('POST', '/biz/x/beauty/work-order/my-tasks'), routes)

if __name__ == '__main__': unittest.main()
