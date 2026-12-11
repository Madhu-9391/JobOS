import http from 'k6/http';
import { check } from 'k6';
function randomSuffix() {
  return Math.random().toString(36).slice(2, 12) + Date.now().toString(36);
}

const base = (__ENV.JOBOS_PUBLIC_BASE_URL ?? 'http://127.0.0.1:28080').replace('localhost', '127.0.0.1');

export const options = {
  vus: 10,
  duration: '60s',
  thresholds: {
    'http_req_failed{phase:load}': ['rate<0.05'],
    'http_req_duration{phase:load}': ['p(95)<5000'],
  },
};

function post(path, body, token, tags) {
  return http.post(`${base}${path}`, JSON.stringify(body), {
    headers: {
      'Content-Type': 'application/json',
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
    },
    tags,
  });
}

function get(path, token, tags) {
  return http.get(`${base}${path}`, {
    headers: token ? { Authorization: `Bearer ${token}` } : {},
    tags,
  });
}

export function setup() {
  const suffix = randomSuffix();
  const email = `k6-setup-${suffix}@example.test`;
  const response = post('/api/auth/register', {
    fullName: 'k6 Load Fixture',
    email,
    password: `Load-${suffix}-9`,
  });
  check(response, { 'setup registration 200': (r) => r.status === 200 });
  const token = response.json('accessToken');
  const resume = post('/api/resumes/master', {
    rawText: 'k6 load fixture master resume with Java Spring Boot PostgreSQL RabbitMQ React Docker JUnit experience.',
  }, token);
  check(resume, { 'setup master resume 200': (r) => r.status === 200 });
  return { token };
}

export default function (data) {
  const suffix = `${__VU}-${__ITER}-${randomSuffix()}`;
  const title = `k6 Load Job ${suffix}`;
  const loadTags = { phase: 'load' };

  const jobResponse = post('/api/jobs/manual', {
    title,
    company: 'k6 Load Company',
    description: 'Java Spring Boot PostgreSQL REST API role for load testing.',
    applyUrl: `https://example.test/load/${suffix}`,
  }, data.token, loadTags);
  check(jobResponse, {
    'manual job 200': (r) => r.status === 200,
    'job has id': (r) => Boolean(r.json('id')),
  });
  const jobId = jobResponse.json('id');

  const applicationResponse = post('/api/applications', { jobId }, data.token, loadTags);
  check(applicationResponse, {
    'application 200': (r) => r.status === 200,
    'application has id': (r) => Boolean(r.json('id')),
  });

  const catalogResponse = get('/api/jobs?size=10&sort=title&direction=asc', data.token, loadTags);
  check(catalogResponse, {
    'catalog 200': (r) => r.status === 200,
    'catalog content array': (r) => Array.isArray(r.json('content')),
  });

  const applicationsResponse = get('/api/applications', data.token, loadTags);
  check(applicationsResponse, {
    'applications 200': (r) => r.status === 200,
    'applications array': (r) => Array.isArray(r.json()),
  });
}
