import { createApp } from 'vue/dist/vue.esm-bundler.js';
import './style.css';

createApp({
  data() {
    return {
      lang: localStorage.getItem('language') || 'zh', me: null, page: 'products',
      productChoices: [], period: 'custom', importantOnly: false, rows: [], trash: false, error: '', busy: false, search: '', form: null,
      username: '', password: '', roleData: null, grants: {},
      start: new Date().toISOString().slice(0, 8) + '01', end: new Date().toISOString().slice(0, 10),
      labels: {
        products: ['产品与库存', 'Products & stock'], documents: ['出入库申请', 'Documents'],
        movements: ['库存流水', 'Movements'], statistics: ['出库统计', 'Statistics'],
        logs: ['操作日志', 'Audit logs'], users: ['账号管理', 'Accounts'],
        permissions: ['角色权限', 'Role permissions'], settings: ['设置', 'Settings'],
        code: ['编号', 'Code'], name: ['名称', 'Name'], specification: ['规格', 'Specification'],
        material: ['材质', 'Material'], unit: ['单位', 'Unit'], note: ['备注', 'Note'],
        stock: ['当前库存', 'Current stock'], important: ['重点产品', 'Important'],
        username: ['用户名', 'Username'], password: ['密码（编辑时留空保持原密码）', 'Password (leave blank to keep)'],
        role: ['角色', 'Role'], enabled: ['启用', 'Enabled'], product_id: ['产品', 'Product'],
        type: ['类型', 'Type'], quantity: ['数量', 'Quantity'], reason: ['原因', 'Reason'],
        id: ['编号', 'ID'], status: ['状态', 'Status'], applicant_name: ['申请人', 'Applicant'],
        created_at: ['创建时间', 'Created'], reviewed_at: ['审核时间', 'Reviewed'],
        review_note: ['审核意见', 'Review note'], deleted_at: ['删除时间', 'Deleted'],
        delta: ['变化量', 'Change'], balance: ['变动后库存', 'Balance'], kind: ['流水类型', 'Kind'],
        document_id: ['申请编号', 'Document'], action: ['操作', 'Action'], entity: ['对象', 'Entity'],
        entity_id: ['对象编号', 'Entity ID'], detail: ['详情', 'Detail'],
        outbound_quantity: ['出库数量', 'Outbound quantity'], outbound_count: ['出库次数', 'Outbound count'],
        last_outbound: ['期间最近出库', 'Latest outbound in period'],
        ADMIN: ['管理员', 'Administrator'], REVIEWER: ['审核员', 'Reviewer'], WAREHOUSE: ['仓管员', 'Warehouse'],
        PENDING: ['待审核', 'Pending'], APPROVED: ['已批准', 'Approved'], REJECTED: ['已驳回', 'Rejected'],
        REVERSED: ['已冲销', 'Reversed'], IN: ['入库', 'Inbound'], OUT: ['出库', 'Outbound'],
        APPROVAL: ['审批记账', 'Approval'], REVERSAL: ['冲销', 'Reversal'],
        submit: ['提交申请', 'Submit documents'], approve: ['审核与冲销', 'Review & reverse'],
        delete: ['删除', 'Delete'], restore: ['恢复', 'Restore'], focus: ['关注等级', 'Focus level'], view: ['查看业务数据', 'View business data']
      }
    };
  },
  computed: {
    pages() {
      const required = { products:'view',documents:'view',movements:'view',statistics:'view',logs:'logs',users:'users',permissions:'permissions' };
      return [...Object.keys(required).filter(p => this.can(required[p])), 'settings'];
    },
    visibleRows() {
      return this.rows.filter(row => !this.importantOnly || row.important).filter(row => JSON.stringify(row).toLowerCase().includes(this.search.toLowerCase()))
        .filter(row => this.page !== 'documents' || Boolean(row.deleted_at) === this.trash);
    },
    columns() {
      const columns = {
        products: ['id','code','name','specification','material','unit','stock','important','deleted_at'],
        documents: ['id','code','name','type','quantity','reason','status','applicant_name','review_note','created_at','reviewed_at','deleted_at'],
        movements: ['id','document_id','code','delta','balance','kind','username','created_at'],
        users: ['id','username','role','enabled'],
        logs: ['id','username','action','entity','entity_id','detail','created_at'],
        statistics: ['code','name','unit','stock','important','outbound_quantity','outbound_count','last_outbound']
      };
      return columns[this.page] || [];
    }
  },
  methods: {
    t(key) { return this.labels[key]?.[this.lang === 'zh' ? 0 : 1] || key; },
    words(zh,en) { return this.lang === 'zh' ? zh : en; },
    can(permission) { return this.me?.permissions.includes(permission); },
    async api(path, body) {
      const response = await fetch('/api' + path, {
        method: body === undefined ? 'GET' : 'POST',
        headers: body === undefined ? {} : { 'Content-Type': 'application/json' },
        body: body === undefined ? undefined : JSON.stringify(body)
      });
      if (!response.ok) {
        const error = await response.json().catch(() => ({}));
        if (response.status === 401) this.me = null;
        throw new Error(error.message || error.detail || response.statusText);
      }
      return response.status === 204 ? null : response.json().catch(() => null);
    },
    async run(work) {
      if (this.busy) return;
      this.busy = true; this.error = '';
      try { await work(); } catch (error) { this.error = error.message; } finally { this.busy = false; }
    },
    async login() {
      await this.run(async () => { this.me = await this.api('/login',{username:this.username,password:this.password}); this.password=''; await this.load(); });
    },
    async load() {
      this.form = null;
      if (this.page === 'settings') return;
      if (this.page === 'permissions') {
        this.roleData = await this.api('/permissions');
        this.grants = Object.fromEntries(this.roleData.roles.map(role => [role, this.roleData.grants.filter(g => g.role === role).map(g => g.permission)]));
        return;
      }
      let query = this.page === 'products' ? '?trash=' + this.trash : '';
      if (this.page === 'statistics') query = '?start=' + this.start + '&end=' + this.end;
      this.rows = await this.api('/' + this.page + query);
      if (this.page === 'documents') this.productChoices = await this.api('/products');
    },
    navigate(page) { this.page=page; this.importantOnly=false; this.trash=false; this.search=''; this.run(() => this.load()); },
    edit(row) {
      if (this.page === 'products') this.form = row ? {...row} : { code:'',name:'',specification:'',material:'',unit:'pcs',note:'' };
      if (this.page === 'users') this.form = row ? {...row,password:''} : {username:'',password:'',role:'WAREHOUSE',enabled:true};
      if (this.page === 'documents') this.form = {product_id:'',type:'IN',quantity:1,reason:'',request_key:crypto.randomUUID()};
    },
    fields() {
      return this.page === 'products' ? ['code','name','specification','material','unit','note'] :
        this.page === 'users' ? ['username','password','role','enabled'] : ['product_id','type','quantity','reason'];
    },
    save() { this.run(async () => { await this.api('/'+this.page,this.form); await this.load(); }); },
    action(row, action) {
      let body={};
      if (['delete','reverse','reject'].includes(action)) {
        const reason = prompt(this.words('请输入操作原因','Enter the reason'));
        if (!reason?.trim()) return;
        body = action === 'reject' ? {approved:false,note:reason} : {reason};
      } else if (!confirm(this.words('确认执行此操作？','Confirm this operation?'))) return;
      if (action === 'approve') body={approved:true,note:''};
      const endpoint = ['approve','reject'].includes(action) ? 'review' : action;
      this.run(async () => { await this.api('/'+this.page+'/'+row.id+'/'+endpoint,body); await this.load(); });
    },
    setPeriod() {
      const now = new Date(), first = new Date(now);
      if (this.period === 'week') first.setDate(now.getDate() - (now.getDay() + 6) % 7);
      if (this.period === 'month') first.setDate(1);
      if (this.period === 'quarter') { first.setDate(1); first.setMonth(Math.floor(now.getMonth()/3)*3); }
      if (this.period === 'year') { first.setDate(1); first.setMonth(0); }
      const date = d => [d.getFullYear(),String(d.getMonth()+1).padStart(2,'0'),String(d.getDate()).padStart(2,'0')].join('-');
      if (this.period !== 'custom') { this.start=date(first); this.end=date(now); this.run(()=>this.load()); }
    },
    setLanguage() { localStorage.setItem('language',this.lang); document.documentElement.lang=this.lang; },
    saveGrants(role) { this.run(async () => { await this.api('/permissions/'+role,this.grants[role]); this.me=await this.api('/me'); }); },
    display(value) {
      if (value === null || value === undefined) return '—';
      if (typeof value === 'boolean') return value ? this.words('是','Yes') : this.words('否','No');
      return this.t(String(value));
    }
  },
  mounted() { this.run(async () => { try { this.me=await this.api('/me'); } catch (error) { if (this.me === null) return; throw error; } await this.load(); }); },
  template: `
    <main v-if="!me" class="login">
      <h1>{{words('成品库存管理','Finished Goods Inventory')}}</h1>
      <form @submit.prevent="login">
        <label>{{words('用户名','Username')}}<input v-model="username" autocomplete="username" required></label>
        <label>{{words('密码','Password')}}<input v-model="password" type="password" autocomplete="current-password" required></label>
        <button :disabled="busy">{{words('登录','Sign in')}}</button>
      </form><p role="alert" class="error">{{error}}</p>
    </main>
    <div v-else class="app">
      <aside><h2>{{words('成品库存','Inventory')}}</h2><nav><button v-for="p in pages" @click="navigate(p)" :class="{active:page===p}">{{t(p)}}</button></nav>
      <p>{{me.username}} · {{t(me.role)}}</p><button @click="run(async()=>{await api('/logout',{});me=null})">{{words('退出','Sign out')}}</button></aside>
      <main><header><h1>{{t(page)}}</h1><span>{{words('单仓库 · 整数数量','Single warehouse · Integer quantities')}}</span></header>
        <p v-if="error" role="alert" class="error">{{error}}</p>
        <section v-if="page==='settings'">
          <label>{{words('界面语言','Language')}}<select v-model="lang" @change="setLanguage"><option value="zh">中文</option><option value="en">English</option></select></label>
          <p>{{words('删除恢复期限','Deletion recovery period')}} · {{me.restoreDays}} {{words('天','days')}}</p>
        </section>
        <section v-else-if="page==='permissions' && roleData">
          <div v-for="role in roleData.roles" class="role"><h2>{{t(role)}}</h2>
            <label v-for="permission in roleData.available" class="check"><input type="checkbox" :value="permission" v-model="grants[role]">{{t(permission)}}</label>
            <button :disabled="busy" @click="saveGrants(role)">{{words('保存权限','Save permissions')}}</button>
          </div>
        </section>
        <template v-else>
          <div class="toolbar"><input v-model="search" :placeholder="words('搜索当前列表','Search current list')">
            <button @click="run(()=>load())" :disabled="busy">{{words('刷新','Refresh')}}</button>
            <button v-if="(page==='products'&&can('products')&&!trash)||(page==='documents'&&can('submit')&&!trash)||(page==='users'&&can('users'))" @click="edit(null)">{{words('新增','Add')}}</button>
            <label v-if="['products','documents'].includes(page)" class="check"><input type="checkbox" v-model="trash" @change="run(()=>load())">{{words('回收站','Recycle bin')}}</label>
          </div>
          <div v-if="page==='statistics'" class="toolbar"><select v-model="period" @change="setPeriod"><option value="custom">{{words('自定义','Custom')}}</option><option value="week">{{words('本周','This week')}}</option><option value="month">{{words('本月','This month')}}</option><option value="quarter">{{words('本季度','This quarter')}}</option><option value="year">{{words('本年','This year')}}</option></select><label class="check"><input type="checkbox" v-model="importantOnly">{{t('important')}}</label><input type="date" v-model="start"><input type="date" v-model="end"><button @click="run(()=>load())">{{words('查询','Apply')}}</button><span>{{words('仅汇总有效出库，库存为当前值','Valid outbound records only; stock is current')}}</span></div>
          <form v-if="form" class="editor" @submit.prevent="save">
            <label v-for="field in fields()">{{t(field)}}
              <select v-if="field==='product_id'" v-model="form[field]" required><option value="" disabled>{{words('选择产品','Select product')}}</option><option v-for="p in productChoices" :value="p.id">{{p.code}} · {{p.name}} ({{p.stock}} {{p.unit}})</option></select><select v-else-if="field==='role'" v-model="form[field]"><option v-for="role in ['ADMIN','REVIEWER','WAREHOUSE']" :value="role">{{t(role)}}</option></select>
              <select v-else-if="field==='type'" v-model="form[field]"><option value="IN">{{t('IN')}}</option><option value="OUT">{{t('OUT')}}</option></select>
              <input v-else-if="field==='enabled'" type="checkbox" v-model="form[field]">
              <input v-else v-model="form[field]" :type="field==='password'?'password':['quantity','product_id'].includes(field)?'number':'text'" :min="1" step="1">
            </label>
            <button :disabled="busy">{{words('保存','Save')}}</button><button type="button" @click="form=null">{{words('取消','Cancel')}}</button>
          </form>
          <div class="table"><table><thead><tr><th v-for="c in columns">{{t(c)}}</th><th>{{words('操作','Actions')}}</th></tr></thead>
          <tbody><tr v-for="r in visibleRows" :key="r.id"><td v-for="c in columns">{{display(r[c])}}</td><td class="actions">
            <button v-if="page==='products'&&!trash&&can('products')||page==='users'" @click="edit(r)">{{words('编辑','Edit')}}</button>
            <button v-if="page==='products'&&!trash&&can('focus')" @click="action(r,'focus')">{{t('focus')}}</button>
            <button v-if="['products','documents'].includes(page)&&!trash&&can('delete')&&r.status!=='APPROVED'&&r.status!=='REVERSED'" @click="action(r,'delete')">{{t('delete')}}</button>
            <button v-if="trash&&can('restore')" @click="action(r,'restore')">{{t('restore')}}</button>
            <template v-if="page==='documents'&&!trash&&can('approve')"><button v-if="r.status==='PENDING'" @click="action(r,'approve')">{{words('批准','Approve')}}</button><button v-if="r.status==='PENDING'" @click="action(r,'reject')">{{words('驳回','Reject')}}</button><button v-if="r.status==='REVERSED'&&can('restore')" @click="action(r,'restore')">{{t('restore')}}</button><button v-if="r.status==='APPROVED'" @click="action(r,'reverse')">{{words('冲销','Reverse')}}</button></template>
          </td></tr><tr v-if="!visibleRows.length"><td :colspan="columns.length+1">{{words('暂无记录','No records')}}</td></tr></tbody></table></div>
        </template>
      </main>
    </div>`
}).mount('#app');
