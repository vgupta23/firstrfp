import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import * as api from '../api/clarifications';
import type { OwnClarification, StaffClarification, VendorClarifications } from '../api/clarifications';
import { ApiError } from '../api/client';
import { ClarificationsPanel, VendorClarificationsSection } from './ClarificationsPanel';

vi.mock('../api/clarifications', async (orig) => ({
  ...(await orig<typeof import('../api/clarifications')>()),
  listStaffClarifications: vi.fn(),
  listVendorClarifications: vi.fn(),
  askClarification: vi.fn(),
  answerClarification: vi.fn(),
  unpublishClarification: vi.fn(),
}));

const EVIL = '<img src=x onerror=alert(1)>';

const item = (n: number, over: Partial<StaffClarification> = {}): StaffClarification => ({
  id: `c${n}`,
  rfiId: 'r1',
  askedByVendorId: `v${n}`,
  askedByVendorLegalName: `Vendor ${n} Ltd`,
  questionText: `Original question ${n} from Vendor ${n}`,
  publicQuestionText: null,
  answerText: null,
  status: 'OPEN',
  askedAt: '2026-02-01T10:00:00Z',
  answeredAt: null,
  lastEditedAt: null,
  answeredBy: null,
  unpublishedAt: null,
  unpublishedBy: null,
  ...over,
});

const answered = (n: number, over: Partial<StaffClarification> = {}) =>
  item(n, {
    status: 'ANSWERED',
    publicQuestionText: `Public question ${n}`,
    answerText: `Answer ${n}`,
    answeredAt: '2026-02-02T10:00:00Z',
    ...over,
  });

function renderStaff(
  items: StaffClarification[],
  props: { isOwner?: boolean; isLegal?: boolean; rfiStatus?: 'PUBLISHED' | 'CLOSED' } = {},
) {
  vi.mocked(api.listStaffClarifications).mockResolvedValue(items);
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  render(
    <QueryClientProvider client={qc}>
      <ClarificationsPanel
        rfiId="r1"
        rfiStatus={props.rfiStatus ?? 'PUBLISHED'}
        isOwner={props.isOwner ?? false}
        isLegal={props.isLegal ?? false}
      />
    </QueryClientProvider>,
  );
}

const own = (n: number, over: Partial<OwnClarification> = {}): OwnClarification => ({
  questionText: `My question ${n}`,
  status: 'PENDING',
  askedAt: `2026-02-0${n}T10:00:00Z`,
  ...over,
});

function renderVendor(data: VendorClarifications, props: { closeAt?: string | null; readOnly?: boolean } = {}) {
  vi.mocked(api.listVendorClarifications).mockResolvedValue(data);
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  render(
    <QueryClientProvider client={qc}>
      <VendorClarificationsSection rfiId="r1" readOnly={props.readOnly ?? false} />
    </QueryClientProvider>,
  );
}

beforeEach(() => {
  vi.clearAllMocks();
});

describe('staff Clarifications panel', () => {
  it('showsVendorNameOriginalTextAndStatusChips_toEveryStaffRole', async () => {
    renderStaff([item(1), answered(2), answered(3, { status: 'UNPUBLISHED' })]);
    const region = await screen.findByRole('region', { name: 'Clarifications' });
    expect(await within(region).findByText('Vendor 1 Ltd')).toBeInTheDocument();
    expect(within(region).getByText(/Original question 1 from Vendor 1/)).toBeInTheDocument();
    const chips = Array.from(region.querySelectorAll('.chip')).map((c) => c.textContent);
    expect(chips).toEqual(['Open', 'Answered', 'Unpublished']);
  });

  it('admin_readOnly_noFormsNoButtons', async () => {
    renderStaff([item(1), answered(2)]);
    await screen.findByText('Vendor 1 Ltd');
    expect(screen.queryByRole('button')).toBeNull();
  });

  it('ownerSme_answerFormPrefilledFromOriginal_withAnonymiseHint', async () => {
    const user = userEvent.setup();
    renderStaff([item(1)], { isOwner: true });
    await user.click(await screen.findByRole('button', { name: /answer clarification 1/i }));
    const pub = screen.getByLabelText(/public question text/i);
    expect(pub).toHaveValue('Original question 1 from Vendor 1');
    expect(screen.getByText(/remove any identifying details/i)).toBeInTheDocument();
  });

  it('answer_sendsEditedPublicTextAndAnswer_andRefreshes', async () => {
    const user = userEvent.setup();
    vi.mocked(api.answerClarification).mockResolvedValue(answered(1));
    renderStaff([item(1)], { isOwner: true });
    await user.click(await screen.findByRole('button', { name: /answer clarification 1/i }));
    const pub = screen.getByLabelText(/public question text/i);
    await user.clear(pub);
    await user.type(pub, 'Anonymised');
    await user.type(screen.getByLabelText(/^answer$/i), 'The answer');
    await user.click(screen.getByRole('button', { name: /publish answer/i }));
    await waitFor(() => expect(api.answerClarification).toHaveBeenCalledWith('c1', 'Anonymised', 'The answer'));
    await waitFor(() => expect(api.listStaffClarifications).toHaveBeenCalledTimes(2));
  });

  it('answer_blankFields_blockedLocally', async () => {
    const user = userEvent.setup();
    renderStaff([item(1)], { isOwner: true });
    await user.click(await screen.findByRole('button', { name: /answer clarification 1/i }));
    await user.click(screen.getByRole('button', { name: /publish answer/i }));
    expect(await screen.findByRole('alert')).toHaveTextContent(/required/i);
    expect(api.answerClarification).not.toHaveBeenCalled();
  });

  it('ownerSme_editPrefillsExistingPublicTextAndAnswer', async () => {
    const user = userEvent.setup();
    renderStaff([answered(2)], { isOwner: true });
    await user.click(await screen.findByRole('button', { name: /edit answer 1/i }));
    expect(screen.getByLabelText(/public question text/i)).toHaveValue('Public question 2');
    expect(screen.getByLabelText(/^answer$/i)).toHaveValue('Answer 2');
  });

  it('legal_seesUnpublish_onlyForAnswered_requiresReason_noAnswerForm', async () => {
    const user = userEvent.setup();
    vi.mocked(api.unpublishClarification).mockResolvedValue(answered(2, { status: 'UNPUBLISHED' }));
    renderStaff([item(1), answered(2)], { isLegal: true });
    await screen.findByText('Vendor 1 Ltd');
    expect(screen.queryByRole('button', { name: /answer clarification/i })).toBeNull();
    expect(screen.queryByRole('button', { name: /unpublish clarification 1/i })).toBeNull();
    await user.click(screen.getByRole('button', { name: /unpublish clarification 2/i }));
    await user.click(screen.getByRole('button', { name: /confirm unpublish/i }));
    expect(await screen.findByRole('alert')).toHaveTextContent(/reason is required/i);
    expect(api.unpublishClarification).not.toHaveBeenCalled();
    await user.type(screen.getByLabelText(/reason/i), 'Contains an error');
    await user.click(screen.getByRole('button', { name: /confirm unpublish/i }));
    await waitFor(() => expect(api.unpublishClarification).toHaveBeenCalledWith('c2', 'Contains an error'));
  });

  it('smeNotOwner_getsNoAnswerForm_andOwnerSmeNoUnpublish', async () => {
    renderStaff([item(1), answered(2)], { isOwner: false });
    await screen.findByText('Vendor 1 Ltd');
    expect(screen.queryByRole('button')).toBeNull();
  });

  it('textRenderedLiterally_inPreWrapElements', async () => {
    renderStaff([answered(1, { questionText: EVIL, publicQuestionText: EVIL, answerText: `${EVIL}\nline2` })]);
    const els = await screen.findAllByText(EVIL, { exact: false });
    expect(els.length).toBeGreaterThan(0);
    expect(document.querySelector('img')).toBeNull();
    expect(els[0]!.className).toContain('addendum-body');
  });

  it('showsApiError', async () => {
    vi.mocked(api.listStaffClarifications).mockRejectedValue(new ApiError(500, 'boom'));
    const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    render(
      <QueryClientProvider client={qc}>
        <ClarificationsPanel rfiId="r1" rfiStatus="PUBLISHED" isOwner={false} isLegal={false} />
      </QueryClientProvider>,
    );
    expect(await screen.findByRole('alert')).toHaveTextContent('boom');
  });
});

describe('vendor Clarifications section', () => {
  it('askForm_countsCharacters_enforcesLimit_andSends', async () => {
    const user = userEvent.setup();
    vi.mocked(api.askClarification).mockResolvedValue(own(1));
    renderVendor({ published: [], mine: [] });
    const box = await screen.findByLabelText(/^your question$/i);
    expect(box).toHaveAttribute('maxlength', '2000');
    expect(screen.getByText('0 / 2000')).toBeInTheDocument();
    await user.type(box, 'Hello?');
    expect(screen.getByText('6 / 2000')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: /ask question/i }));
    await waitFor(() => expect(api.askClarification).toHaveBeenCalledWith('r1', 'Hello?'));
    await waitFor(() => expect(box).toHaveValue(''));
  });

  it('blankQuestion_blockedLocally', async () => {
    const user = userEvent.setup();
    renderVendor({ published: [], mine: [] });
    await user.type(await screen.findByLabelText(/^your question$/i), '   ');
    await user.click(screen.getByRole('button', { name: /ask question/i }));
    expect(api.askClarification).not.toHaveBeenCalled();
  });

  it('readOnly_disablesForm_withMessage', async () => {
    renderVendor({ published: [], mine: [] }, { readOnly: true });
    expect(await screen.findByLabelText(/^your question$/i)).toBeDisabled();
    expect(screen.getByRole('button', { name: /ask question/i })).toBeDisabled();
    expect(screen.getByText(/no longer accepting questions/i)).toBeInTheDocument();
  });

  it('limitReached_disablesForm_withClearMessage', async () => {
    const mine = Array.from({ length: 20 }, (_, i) => own(1, { questionText: `q${i}` }));
    renderVendor({ published: [], mine });
    expect(await screen.findByLabelText(/^your question$/i)).toBeDisabled();
    expect(screen.getByText(/limit of 20 questions/i)).toBeInTheDocument();
  });

  it('serverError_shown', async () => {
    const user = userEvent.setup();
    vi.mocked(api.askClarification).mockRejectedValue(new ApiError(429, 'You are asking too quickly'));
    renderVendor({ published: [], mine: [] });
    await user.type(await screen.findByLabelText(/^your question$/i), 'Hi');
    await user.click(screen.getByRole('button', { name: /ask question/i }));
    expect(await screen.findByRole('alert')).toHaveTextContent('too quickly');
  });

  it('ownQuestions_showStatusLabels', async () => {
    renderVendor({
      published: [],
      mine: [
        own(1, { status: 'PENDING' }),
        own(2, { status: 'ANSWERED', questionText: 'My answered one' }),
        own(3, { status: 'WITHDRAWN_BY_STAFF', questionText: 'My withdrawn one' }),
      ],
    });
    const mine = await screen.findByRole('list', { name: 'Your questions' });
    expect(within(mine).getByText('Pending')).toBeInTheDocument();
    expect(within(mine).getByText('Answered')).toBeInTheDocument();
    expect(within(mine).getByText('Withdrawn by staff')).toBeInTheDocument();
    expect(within(mine).getByText('My withdrawn one')).toBeInTheDocument();
  });

  it('publishedList_rendersMarkupAsLiteralText_inPreWrap_inGivenOrder', async () => {
    renderVendor({
      published: [
        { publicQuestionText: `${EVIL} newest`, answerText: `${EVIL}\nsecond line`, answeredAt: '2026-02-03T10:00:00Z' },
        { publicQuestionText: 'older question', answerText: 'older answer', answeredAt: '2026-02-02T10:00:00Z' },
      ],
      mine: [],
    });
    const list = await screen.findByRole('list', { name: 'Published questions and answers' });
    expect(document.querySelector('img')).toBeNull();
    const items = within(list).getAllByRole('listitem');
    expect(items[0]).toHaveTextContent('<img src=x onerror=alert(1)> newest');
    expect(items[1]).toHaveTextContent('older question');
    expect(within(items[0]!).getByText(/second line/).className).toContain('addendum-body');
  });

  it('noPublished_showsEmptyHint', async () => {
    renderVendor({ published: [], mine: [] });
    expect(await screen.findByText(/no published questions yet/i)).toBeInTheDocument();
  });
});
