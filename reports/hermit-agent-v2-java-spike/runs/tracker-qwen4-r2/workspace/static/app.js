/* Issue tracker frontend: talks to the REST API and renders the board. */
const { createApp } = Vue;

const COLUMNS = [
  { status: 'open', label: 'Open' },
  { status: 'in_progress', label: 'In progress' },
  { status: 'done', label: 'Done' },
];

createApp({
  data() {
    return {
      projects: [],
      projectId: 0,
      newProjectName: '',
      issues: [],
      total: 0,
      stats: { open: 0, in_progress: 0, done: 0, total: 0 },
      pageOffset: 0,
      pageSize: 50,
      statusFilter: '',
      priorityFilter: '',
      search: '',
      showNewIssue: false,
      issueForm: { title: '', description: '', priority: 'medium' },
      openIssueData: null,
      comments: [],
      commentForm: { body: '', author: '' },
      error: '',
      notice: '',
    };
  },
  computed: {
    project() {
      return this.projects.find((p) => p.id === this.projectId) || null;
    },
    columns() {
      return COLUMNS.map((col) => ({
        ...col,
        issues: this.issues.filter((i) => i.status === col.status),
      }));
    },
    resultCount() {
      if (!this.project) return '';
      const from = this.issues.length === 0 ? 0 : this.pageOffset + 1;
      const to = this.pageOffset + this.issues.length;
      return `Issues ${from}-${to} of ${this.total}${this.hasFilters() ? ' matching' : ''} (newest first)`;
    },
  },
  methods: {
    hasFilters() {
      return Boolean(this.statusFilter || this.priorityFilter || this.search.trim());
    },
    async api(path, options = {}) {
      const res = await fetch(path, {
        headers: { 'Content-Type': 'application/json' },
        ...options,
      });
      const text = await res.text();
      let data = null;
      if (text) {
        try { data = JSON.parse(text); } catch (e) { data = { raw: text }; }
      }
      if (!res.ok) {
        const message = (data && data.error && data.error.message) || `Request failed (${res.status})`;
        const err = new Error(message);
        err.status = res.status;
        throw err;
      }
      return data;
    },
    showError(e) {
      this.error = e.message || String(e);
      this.notice = '';
    },
    setNotice(message) {
      this.notice = message;
      this.error = '';
    },
    async loadProjects() {
      try {
        this.projects = await this.api('/api/projects');
        if (!this.projects.length) {
          this.projectId = 0;
          return;
        }
        // keep the current selection when the project still exists
        if (!this.project) {
          await this.selectProject(this.projects[0].id);
        }
      } catch (e) {
        this.showError(e);
      }
    },
    async createProject() {
      const name = this.newProjectName.trim();
      if (!name) {
        this.showError(new Error('Project name is required'));
        return;
      }
      try {
        const created = await this.api('/api/projects', { method: 'POST', body: JSON.stringify({ name }) });
        this.newProjectName = '';
        this.projectId = created.id;   // select it before loadProjects() refreshes the list
        await this.loadProjects();
        this.setNotice(`Created project ${created.name}`);
      } catch (e) {
        this.showError(e);
      }
    },
    async deleteProject() {
      if (!this.project) return;
      if (!confirm(`Delete project ${this.project.name}?`)) return;
      try {
        await this.api(`/api/projects/${this.project.id}`, { method: 'DELETE' });
        this.projectId = 0;
        this.issues = [];
        await this.loadProjects();
        this.setNotice(`Deleted project ${this.project.name}`);
      } catch (e) {
        this.showError(e);
      }
    },
    async selectProject(id) {
      this.error = '';
      this.statusFilter = '';
      this.priorityFilter = '';
      this.search = '';
      await this.loadStats();
      await this.loadIssues();
    },
    async loadStats() {
      if (!this.projectId) return;
      try {
        this.stats = await this.api(`/api/projects/${this.projectId}/stats`);
      } catch (e) {
        this.showError(e);
      }
    },
    async loadIssues() {
      if (!this.projectId) return;
      const params = new URLSearchParams();
      if (this.statusFilter) params.set('status', this.statusFilter);
      if (this.priorityFilter) params.set('priority', this.priorityFilter);
      if (this.search.trim()) params.set('q', this.search.trim());
      params.set('limit', String(this.pageSize));
      params.set('offset', String(this.pageOffset));
      try {
        const page = await this.api(`/api/projects/${this.projectId}/issues?${params}`);
        this.issues = page.items.map((i) => ({ ...i, nextStatus: '' }));
        this.total = page.total;
        await this.loadStats();
      } catch (e) {
        this.showError(e);
      }
    },
    allowedTargets(issue) {
      // mirror of the server rule: open -> in_progress -> done, or in_progress -> open
      if (issue.status === 'open') return ['in_progress'];
      if (issue.status === 'in_progress') return ['done', 'open'];
      return [];
    },
    async createIssue() {
      const title = this.issueForm.title.trim();
      if (!title) {
        this.showError(new Error('Title is required'));
        return;
      }
      try {
        const created = await this.api(`/api/projects/${this.projectId}/issues`, {
          method: 'POST',
          body: JSON.stringify({
            title,
            description: this.issueForm.description,
            priority: this.issueForm.priority,
          }),
        });
        this.showNewIssue = false;
        this.issueForm = { title: '', description: '', priority: 'medium' };
        await this.loadIssues();
        this.setNotice(`Created issue ${created.id}: ${created.title}`);
      } catch (e) {
        this.showError(e);
      }
    },
    async moveIssue(issue) {
      const target = issue.nextStatus;
      if (!target) return;
      try {
        const updated = await this.api(`/api/issues/${issue.id}/status`, {
          method: 'PATCH',
          body: JSON.stringify({ status: target }),
        });
        await this.loadIssues();
        this.setNotice(`Issue ${updated.id} moved to ${updated.status}`);
      } catch (e) {
        // show the server's refusal, and reload the board so the card reflects reality
        this.showError(e);
        issue.nextStatus = '';
        await this.loadIssues();
      }
    },
    async deleteIssue(issue) {
      if (!confirm(`Delete issue ${issue.id} "${issue.title}"?`)) return;
      try {
        await this.api(`/api/issues/${issue.id}`, { method: 'DELETE' });
        if (this.openIssueData && this.openIssueData.id === issue.id) this.closeIssue();
        await this.loadIssues();
        this.setNotice(`Deleted issue ${issue.id}`);
      } catch (e) {
        this.showError(e);
      }
    },
    async openIssue(issue) {
      this.openIssueData = issue;
      this.commentForm = { body: '', author: '' };
      await this.loadComments();
    },
    async loadComments() {
      if (!this.openIssueData) return;
      try {
        this.comments = await this.api(`/api/issues/${this.openIssueData.id}/comments`);
      } catch (e) {
        this.showError(e);
      }
    },
    async addComment() {
      const body = this.commentForm.body.trim();
      if (!body) {
        this.showError(new Error('Comment text is required'));
        return;
      }
      try {
        await this.api(`/api/issues/${this.openIssueData.id}/comments`, {
          method: 'POST',
          body: JSON.stringify({ body, author: this.commentForm.author.trim() || 'anonymous' }),
        });
        this.commentForm = { body: '', author: '' };
        await this.loadComments();
        this.setNotice('Comment added');
      } catch (e) {
        this.showError(e);
      }
    },
    closeIssue() {
      this.openIssueData = null;
      this.comments = [];
    },
  },
  mounted() {
    this.loadProjects();
  },
}).mount('#app');
