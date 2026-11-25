import { useEffect, useId, useState } from 'react';
import { keepPreviousData, useMutation, useQuery } from '@tanstack/react-query';
import { addBankQuestions, listBank, rfiKeys, type Rfi } from '../api/rfis';
import { ErrorAlert } from './ErrorAlert';
import { parseObject, questionTitle } from './surveyJson';

interface Props {
  rfiId: string;
  onAdded(rfi: Rfi): void;
  /** When set, adding is disabled and this explains why. */
  blockedReason?: string;
  /** When set, the user must confirm this message before adding. */
  confirmMessage?: string;
}

export function QuestionBankPicker({ rfiId, onAdded, blockedReason, confirmMessage }: Props) {
  const id = useId();
  const [category, setCategory] = useState('');
  const [search, setSearch] = useState('');
  const [applied, setApplied] = useState({ category: '', q: '' });
  const [selected, setSelected] = useState<string[]>([]);

  useEffect(() => {
    const t = setTimeout(() => setApplied({ category: category.trim(), q: search.trim() }), 250);
    return () => clearTimeout(t);
  }, [category, search]);

  const bank = useQuery({
    queryKey: rfiKeys.bank(applied.category, applied.q),
    queryFn: () => listBank(applied.category, applied.q),
    placeholderData: keepPreviousData,
  });

  const add = useMutation({
    mutationFn: (ids: string[]) => addBankQuestions(rfiId, ids),
    onSuccess: (rfi) => {
      setSelected([]);
      onAdded(rfi);
    },
  });

  const toggle = (qid: string) =>
    setSelected((s) => (s.includes(qid) ? s.filter((x) => x !== qid) : [...s, qid]));

  const submit = () => {
    if (confirmMessage && !window.confirm(confirmMessage)) return;
    add.mutate(selected);
  };

  return (
    <section aria-label="Question bank" className="panel">
      <h2>Question bank</h2>
      <div className="row">
        <label htmlFor={`${id}-cat`}>Category</label>
        <input id={`${id}-cat`} value={category} onChange={(e) => setCategory(e.target.value)} />
        <label htmlFor={`${id}-q`}>Search</label>
        <input id={`${id}-q`} value={search} onChange={(e) => setSearch(e.target.value)} />
      </div>
      <ErrorAlert error={bank.error ?? add.error} />
      {bank.isPending && <p role="status">Loading questions…</p>}
      <ul className="bank-list">
        {bank.data?.map((item) => {
          const q = parseObject(item.questionJson);
          const title = questionTitle(q);
          return (
            <li key={item.id}>
              <label>
                <input
                  type="checkbox"
                  checked={selected.includes(item.id)}
                  onChange={() => toggle(item.id)}
                />{' '}
                <span>{title}</span>
              </label>
              {item.category && <span className="muted"> ({item.category})</span>}
            </li>
          );
        })}
      </ul>
      {bank.data?.length === 0 && <p className="muted">No questions match.</p>}
      {blockedReason && <p className="muted">{blockedReason}</p>}
      <button
        type="button"
        onClick={submit}
        disabled={selected.length === 0 || !!blockedReason || add.isPending}
      >
        Add selected{selected.length > 0 ? ` (${selected.length})` : ''}
      </button>
    </section>
  );
}
