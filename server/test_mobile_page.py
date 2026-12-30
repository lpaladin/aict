import unittest
from codex_mobile import mobile_page

class HistoryTests(unittest.TestCase):
    def test_roundtrip(self):
        rows = [{'id':str(i),'type':'agentMessage','text':str(i)} for i in range(10000)]
        raw = {'turns':[{'id':'one','items':rows}]}
        query = {}
        seen = []
        while True:
            result = mobile_page(raw,query)
            batch = result['thread']['turns'][0]['items']
            self.assertLessEqual(len(batch),30)
            seen = batch + seen
            if not result['page']['before']: break
            query = {'before':result['page']['before']}
        self.assertEqual(seen, rows)
        self.assertEqual(mobile_page(raw,{'after':'9'})['thread']['turns'][0]['items'],rows[10:40])
        with self.assertRaises(ValueError): mobile_page(raw,{'before':'missing'})
    def test_details(self):
        item = {'id':'big','type':'commandExecution','aggregatedOutput':'x'*100000}
        raw = {'turns':[{'id':'one','items':[item]},{'id':'failed','status':'failed','items':[],'error':'failure'}]}
        turns = mobile_page(raw,{})['thread']['turns']
        self.assertEqual(len(turns[0]['items'][0]['preview']),4096)
        self.assertEqual(turns[1]['error'],'failure')
        self.assertEqual(mobile_page(raw,{'detail':'big'})['item'],item)
        self.assertEqual(mobile_page({'turns':[]},{})['thread']['turns'],[])
