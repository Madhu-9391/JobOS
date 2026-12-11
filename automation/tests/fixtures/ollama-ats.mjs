import http from 'node:http';

const keywords = {
  requiredSkills: ['Java', 'Spring Boot', 'PostgreSQL', 'Git'],
  preferredSkills: [], yearsExperience: 2, educationLevel: 'none', tools: [],
};
const assessment = {
  score: 12,
  rationale: 'Fixture assessment found limited evidence of the role responsibilities.',
};

http.createServer(async (req, res) => {
  const send = (status, body) => {
    res.writeHead(status, { 'content-type': 'application/json' });
    res.end(JSON.stringify(body));
  };
  if (req.method === 'POST' && req.url === '/api/chat') {
    const chunks = [];
    for await (const chunk of req) chunks.push(chunk);
    const request = JSON.parse(Buffer.concat(chunks).toString('utf8'));
    const system = request.messages.find(message => message.role === 'system')?.content ?? '';
    const result = system.includes('demonstrated background fits') ? assessment :
      system.includes('structured hiring keywords') ? keywords : null;
    if (result) return send(200, { message: { role: 'assistant', content: JSON.stringify(result) }, done: true });
  }
  if (req.method === 'POST' && req.url === '/api/embeddings') {
    return send(200, { embedding: [1, ...Array(767).fill(0)] });
  }
  if (req.method === 'GET' && req.url === '/api/tags') return send(200, { models: [] });
  return send(404, { error: 'Unknown ATS fixture request' });
}).listen(3491, '0.0.0.0');
