import { useEffect, useId, useState } from 'react';
import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { listBank, rfiKeys, type BankQuestion } from '../api/rfis';
import { createBankItem, deactivateBankItem, updateBankItem } from '../api/staff';
import { useAuth } from '../auth/AuthContext';
import { ADMIN, LEGAL } from '../auth/roles';
import { ErrorAlert } from '../components/ErrorAlert';
import { parseObject, questionTitle } from '../components/surveyJson';

const MAX_JSON_BYTES = 64 * 1024;
const TEMPLATE = '{\n  "type": "text",\n  "name": "question1",\n  "title": "Your question"\n}';

/** Returns an error message, or null when the text is a JSON object with a string name and type. */
function validateQuestionJson(text: string): string | null {
  if (new TextEncoder().encode(text).length > MAX_JSON_BYTES) return 'The question JSON must be at most 64 KB';
  let v: unknown;
  try {
    v = JSON.parse(text);
  } catch {
    return 'The question must be valid JSON';
  }
  const o = v as Record<string, unknown>;
  if (!v || typeof v !== 'object' || Array.isArray(v) || typeof o.name !== 'string' || !o.name || typeof o.type !== 'string' || !o.type) {
    return 'The question must be a JSON object with a name and type';
  }
  return null;
}

interface Draft {
  id: string | null;
  category: string;
  tags: string;
  json: string;
}

function Editor({ draft, onDone }: { draft: Draft; onDone(): void }) {
  const id = useId();
  const qc = useQueryClient();
  const [d, setD] = useState(draft);
  const [localError, setLocalError] = useState<string | null>(null);
  const save = useMutation({
    mutationFn: () => {
      const input = {
        category: d.category.trim() || null,
        tags: d.tags.split(',').map((t) => t.trim()).filter(Boolean),
        questionJson: d.json.trim(),
      };
      return d.id ? updateBankItem(d.id, input) : createBankItem(input);
    },
    onSuccess: () => {
      void qc.invalidateQueries({ queryKey: ['bank'] });
      onDone();
    },
  });
  const submit = () => {
    const err = validateQuestionJson(d.json);
    setLocalError(err);
    if (!err) save.mutate();
  };
  return (
    <div className="panel">
      <h2>{d.id ? 'Edit question' : 'Add question'}</h2>
      <div className="row">
        <label htmlFor={`${id}-cat`}>Edit category</label>
        <input id={`${id}-cat`} value={d.category} maxLength={128} onChange={(e) => setD({ ...d, category: e.target.value })} />
        <label htmlFor={`${id}-tags`}>Tags (comma separated)</label>
        <input id={`${id}-tags`} value={d.tags} onChange={(e) => setD({ ...d, tags: e.target.value })} />
      </div>
      <label htmlFor={`${id}-json`}>Question JSON</label>
      <textarea id={`${id}-json`} rows={8} spellCheck={false} value={d.json} onChange={(e) => setD({ ...d, json: e.target.value })} />
      <p className="muted">{new TextEncoder().encode(d.json).length} / {MAX_JSON_BYTES} bytes</p>
      {localError && <p role="alert" className="error">{localError}</p>}
      {!localError && <ErrorAlert error={save.error} />}
      <div className="row">
        <button type="button" onClick={submit} disabled={save.isPending}>Save</button>
        <button type="button" onClick={onDone}>Cancel</button>
      </div>
    </div>
  );
}

export function QuestionBankPage() {
  const { user } = useAuth();
  const roles = user?.roles ?? [];
  const canManage = roles.includes(LEGAL) || roles.includes(ADMIN);
  const qc = useQueryClient();
  const [category, setCategory] = useState('');
  const [search, setSearch] = useState('');
  const [applied, setApplied] = useState({ category: '', q: '' });
  const [draft, setDraft] = useState<Draft | null>(null);

  useEffect(() => {
    const t = setTimeout(() => setApplied({ category: category.trim(), q: search.trim() }), 250);
    return () => clearTimeout(t);
  }, [category, search]);

  const bank = useQuery({
    queryKey: rfiKeys.bank(applied.category, applied.q),
    queryFn: () => listBank(applied.category, applied.q),
    placeholderData: keepPreviousData,
  });
  const deactivate = useMutation({
    mutationFn: (id: string) => deactivateBankItem(id),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['bank'] }),
  });

  const edit = (item: BankQuestion) =>
    setDraft({ id: item.id, category: item.category ?? '', tags: item.tags.join(', '), json: item.questionJson });

  return (
    <section>
      <h1>Question bank</h1>
      <div className="row">
        <label htmlFor="bank-cat">Category</label>
        <input id="bank-cat" value={category} onChange={(e) => setCategory(e.target.value)} />
        <label htmlFor="bank-q">Search</label>
        <input id="bank-q" value={search} onChange={(e) => setSearch(e.target.value)} />
        <button type="button" className="btn-accent" onClick={() => setDraft({ id: null, category: '', tags: '', json: TEMPLATE })}>Add question</button>
      </div>
      {draft && <Editor key={draft.id ?? 'new'} draft={draft} onDone={() => setDraft(null)} />}
      <ErrorAlert error={bank.error ?? deactivate.error} />
      {bank.isPending && <p role="status">Loading questions…</p>}
      {bank.data?.length === 0 && <p className="muted">No questions match.</p>}
      <ul className="bank-list">
        {bank.data?.map((item) => {
          const title = questionTitle(parseObject(item.questionJson));
          return (
            <li key={item.id}>
              <span>{title}</span>
              {item.category && <> <span className="muted">Category:</span> <span>{item.category}</span></>}
              {item.tags.map((t) => <span key={t} className="badge">{t}</span>)}
              {canManage && (
                <>
                  {' '}
                  <button type="button" aria-label={`Edit ${title}`} onClick={() => edit(item)}>Edit</button>{' '}
                  <button
                    type="button"
                    aria-label={`Deactivate ${title}`}
                    disabled={deactivate.isPending}
                    onClick={() => {
                      if (window.confirm('Deactivate this question? It will no longer be offered for new RFIs.')) deactivate.mutate(item.id);
                    }}
                  >
                    Deactivate
                  </button>
                </>
              )}
            </li>
          );
        })}
      </ul>
    </section>
  );
}
