const form = document.querySelector('#scan-form');
const button = document.querySelector('#submit');
const errorMessage = document.querySelector('#error');
const status = document.querySelector('#status');
const results = document.querySelector('#results');

form.addEventListener('submit', async (event) => {
  event.preventDefault();
  button.disabled = true;
  button.textContent = 'Analyzing…';
  errorMessage.hidden = true;
  results.hidden = true;
  results.replaceChildren();
  status.textContent = 'Inspecting the default branch…';

  try {
    const response = await fetch('/api/repositories/analyze', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ repositoryUrl: new FormData(form).get('repository') }),
    });
    const data = await response.json();
    if (!response.ok) throw new Error(data.detail || 'The repository could not be analyzed.');

    status.textContent = `${data.repository} · ${data.branch} · ${data.commitSha.slice(0, 12)}`;
    if (data.candidates.length === 0) {
      results.textContent = 'No Maven, Python, npm, or Dockerfile markers were found.';
    }

    for (const candidate of data.candidates) {
      const row = document.createElement('div');
      row.className = 'result-row';
      const directory = document.createElement('strong');
      directory.textContent = candidate.directory === '.' ? 'Repository root' : candidate.directory;
      const files = document.createElement('div');
      for (const file of candidate.files) {
        const tag = document.createElement('code');
        tag.textContent = file;
        files.append(tag);
      }
      row.append(directory, files);
      results.append(row);
    }
    results.hidden = false;
  } catch (error) {
    status.textContent = 'Scan failed.';
    errorMessage.textContent = error instanceof TypeError ? 'Could not reach the DeVibe server.' : error.message;
    errorMessage.hidden = false;
  } finally {
    button.disabled = false;
    button.textContent = 'Analyze repository';
  }
});
