import http from 'node:http';

let state = 'initial';
function posting(title) {
  return {
    id: 1451, title, location: {name:'Bengaluru'},
    content: 'Develop production Java and Spring Boot applications with Git.',
    absolute_url:'https://example.com/careers/1451',
  };
}

http.createServer((request, response) => {
  const path = new URL(request.url, 'http://localhost').pathname;
  const send = (status, body) => {
    response.writeHead(status, {'content-type':'application/json'});
    response.end(JSON.stringify(body));
  };
  const control = path.match(/^\/fixture\/(initial|updated|outage|closed)$/);
  if (request.method === 'POST' && control) {
    state = control[1];
    return send(200, {state});
  }
  if (path === '/greenhouse/demo/jobs') {
    if (state === 'outage') return send(503, {error:'Fixture outage'});
    const jobs = state === 'closed' ? [] : [posting(state === 'initial' ? 'Java Developer' : 'Java Developer II')];
    return send(200, {jobs, meta:{total:jobs.length}});
  }
  if (path === '/lever/demo') return send(200, [{
    id:'lever-qa', text:'Java Engineer', categories:{location:'Pune'}, workplaceType:'hybrid',
    descriptionPlain:'Develop Java services', applyUrl:'https://example.com/lever/apply',
  }]);
  if (path === '/ashby/Demo') return send(200, {jobs:[{
    title:'Java Backend Developer', location:'Bengaluru', isListed:true, workplaceType:'Remote',
    descriptionPlain:'Develop Java services', jobUrl:'https://example.com/ashby/posting', applyUrl:'https://example.com/ashby/apply',
  }]});
  return send(404, {error:'Unknown test board'});
}).listen(3492, '0.0.0.0');
