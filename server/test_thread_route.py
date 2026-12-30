import unittest, tempfile, pathlib, types, json
from unittest.mock import AsyncMock
from codex_mobile import DeviceProject

class NavigationTests(unittest.IsolatedAsyncioTestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.p = DeviceProject(types.SimpleNamespace(data=pathlib.Path(folder.name)), 'mock')
        self.p.state['threads'] = [{'id':'a'}, {'id':'b','title':'相册'}, {'id':'c','persisted':False}]
        self.p.active['a'] = 't'
        self.p.write = AsyncMock()

    async def call(self, method, **options):
        await self.p.phone_tool({'id':1,'params':{'tool':'phone_call','threadId':'a','turnId':'t',
            'arguments':{'method':method,'params':options}}})
        return self.p.write.call_args.args[0]['result']

    async def test_list(self):
        response = await self.call('session.list')
        self.assertEqual([e['threadId'] for e in json.loads(response['contentItems'][0]['text'])['result']], ['b'])

    async def test_open(self):
        self.assertTrue((await self.call('session.open', threadId='b', draft='查进度'))['success'])
        self.assertEqual(self.p.navigation[('a','t')],dict(threadId='a',target='b',draft='查进度'))

    async def test_invalid(self):
        for target in ['a','c','unknown']:
            self.assertFalse((await self.call('session.open',threadId=target))['success'])
        self.p.active.clear()
        self.assertFalse((await self.call('session.open',threadId='b'))['success'])
        self.assertFalse(self.p.navigation)

    async def test_new_topic(self):
        self.assertFalse((await self.call('session.new'))['success'])
        original = {'model':'test','input':[{'type':'text','text':'新问题'},{'type':'localImage','path':'mock'}]}
        self.p.topic_inputs[('a','t')] = original
        self.assertTrue((await self.call('session.new',text='篡改'))['success'])
        self.assertFalse((await self.call('session.new'))['success'])
        self.assertEqual(self.p.navigation[('a','t')],{'newTopic':original})
        self.p.dispatch = AsyncMock(side_effect=[{'thread':{'id':'b'}},{}])
        self.p.broadcast = AsyncMock()
        await self.p.continue_topic(('a','t'), original)
        self.assertEqual(self.p.dispatch.await_args.args,('turn/start',dict(original,threadId='b')))
        self.assertEqual(self.p.broadcast.await_args.args[0]['method'],'aict/openSession')

    async def test_new_failure(self):
        self.p.dispatch = AsyncMock(side_effect=RuntimeError('offline'))
        self.p.broadcast = AsyncMock()
        await self.p.continue_topic(('a','t'),{'input':[]})
        self.assertEqual(self.p.broadcast.await_args.args[0]['method'],'aict/topicFailed')
