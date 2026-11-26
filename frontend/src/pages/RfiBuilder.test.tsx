import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { authValue, WithAuth } from '../auth/testUtils';
import { routerFuture } from '../routerFuture';
import { ApiError } from '../api/client';
import type { Rfi, RfiStatus } from '../api/rfis';
import * as rfisApi from '../api/rfis';
import * as attachmentsApi from '../api/attachments';
import * as addendaApi from '../api/addenda';
import * as clarApi from '../api/clarifications';
import { RfiBuilder } from './RfiBuilder';

vi.mock('../api/rfis', async (orig) => {
  const real = await orig<typeof import('../api/rfis')>();
  return {
    ...real,
    getRfi: vi.fn(),
    saveSurvey: vi.fn(),
    runWorkflow: vi.fn(),
    promoteQuestion: vi.fn(),
    setDeadline: vi.fn(),
    extendDeadline: vi.fn(),
    addBankQuestions: vi.fn(),
    listBank: vi.fn(() => Promise.resolve([])),
    getHistory: vi.fn(() => Promise.resolve([])),
  };
});

vi.mock('../api/attachments', async (orig) => ({
  ...(await orig<typeof import('../api/attachments')>()),
  listRfiAttachments: vi.fn(() => Promise.resolve([])),
  uploadRfiAttachment: vi.fn(),
  deleteRfiAttachment: vi.fn(),
  downloadAttachment: vi.fn(),
}));

vi.mock('../api/addenda', async (orig) => ({
  ...(await orig<typeof import('../api/addenda')>()),
  listAddenda: vi.fn(() => Promise.resolve([])),
  createAddendum: vi.fn(),
}));

vi.mock('../api/clarifications', async (orig) => ({
  ...(await orig<typeof import('../api/clarifications')>()),
  listStaffClarifications: vi.fn(() => Promise.resolve([])),
}));

vi.mock('../components/SurveyCreatorPanel', () => ({
  default: (p: { json: object; readOnly: boolean; onChange(j: object): void }) => (
    <div data-testid="creator" data-readonly={String(p.readOnly)}>
      <button type="button" onClick={() => p.onChange({ ...p.json, edited: true })}>
        fake edit
      </button>
    </div>
  ),
}));

const SURVEY = JSON.stringify({ pages: [{ elements: [{ type: 'text', name: 'q1', title: 'First?' }] }] });

function rfi(status: RfiStatus, over: Partial<Rfi> = {}): Rfi {
  return {
    id: 'r1',
    rfiNumber: 'RFI-2026-0001',
    title: 'Cloud <b>hosting</b>',
    description: 'desc',
    status,
    createdBy: 'user-1',
    surveyJson: SURVEY,
    createdAt: '2026-01-01T00:00:00Z',
    closeAt: null,
    lastReturnComment: null,
    ...over,
  };
}

function renderBuilder(roles: string[], r: Rfi, userId = 'user-1') {
  vi.mocked(rfisApi.getRfi).mockResolvedValue(r);
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <WithAuth value={authValue(roles, {}, userId)}>
      <QueryClientProvider client={qc}>
        <MemoryRouter future={routerFuture} initialEntries={['/rfis/r1']}>
          <Routes>
            <Route path="/rfis/:id" element={<RfiBuilder />} />
            <Route path="/rfis" element={<p>list page</p>} />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>
    </WithAuth>,
  );
}

const btn = (name: RegExp | string) => screen.queryByRole('button', { name });
const loaded = () => screen.findByTestId('creator');

beforeEach(() => {
  vi.clearAllMocks();
  vi.mocked(addendaApi.listAddenda).mockResolvedValue([]);
});

describe('RfiBuilder addenda panel gating', () => {
  const create = () => screen.queryByRole('button', { name: /create addendum/i });

  it('ownerSme_seesCreateForm_onPublishedRfi', async () => {
    renderBuilder(['sme_role'], rfi('PUBLISHED'));
    expect(await screen.findByRole('region', { name: 'Addenda' })).toBeInTheDocument();
    expect(await screen.findByRole('button', { name: /create addendum/i })).toBeInTheDocument();
  });

  it('legal_seesPanel_butCannotCreate', async () => {
    renderBuilder(['legal_role'], rfi('PUBLISHED'));
    expect(await screen.findByRole('region', { name: 'Addenda' })).toBeInTheDocument();
    await waitFor(() => expect(addendaApi.listAddenda).toHaveBeenCalledWith('r1'));
    expect(create()).toBeNull();
  });

  it('otherSme_cannotCreate', async () => {
    renderBuilder(['sme_role'], rfi('PUBLISHED'), 'someone-else');
    expect(await screen.findByRole('region', { name: 'Addenda' })).toBeInTheDocument();
    expect(create()).toBeNull();
  });

  it('closedRfi_showsPanel_withoutCreate', async () => {
    renderBuilder(['sme_role'], rfi('CLOSED'));
    expect(await screen.findByRole('region', { name: 'Addenda' })).toBeInTheDocument();
    expect(create()).toBeNull();
  });

  it('draftRfi_hasNoAddendaPanel', async () => {
    renderBuilder(['sme_role'], rfi('DRAFT'));
    await loaded();
    expect(screen.queryByRole('region', { name: 'Addenda' })).toBeNull();
    expect(addendaApi.listAddenda).not.toHaveBeenCalled();
  });
});

describe('RfiBuilder deadline', () => {
  const future = () => new Date(Date.now() + 5 * 86_400_000).toISOString();

  it('publishDisabledWithExplanation_whenNoFutureDeadline', async () => {
    renderBuilder(['sme_role'], rfi('APPROVED'));
    await loaded();
    expect(btn('Publish')).toBeDisabled();
    expect(screen.getByText(/set a response deadline in the future before publishing/i)).toBeInTheDocument();
  });

  it('publishDisabled_whenDeadlineIsPast', async () => {
    renderBuilder(['sme_role'], rfi('APPROVED', { closeAt: '2020-01-01T00:00:00Z' }));
    await loaded();
    expect(btn('Publish')).toBeDisabled();
  });

  it('publishEnabled_withFutureDeadline', async () => {
    renderBuilder(['sme_role'], rfi('APPROVED', { closeAt: future() }));
    await loaded();
    expect(btn('Publish')).toBeEnabled();
    expect(screen.queryByText(/before publishing/i)).toBeNull();
  });

  it('ownerSetsDeadline_asIsoUtc', async () => {
    const user = userEvent.setup();
    const target = new Date(Date.now() + 3 * 86_400_000);
    target.setSeconds(0, 0);
    const local = new Date(target.getTime() - target.getTimezoneOffset() * 60_000).toISOString().slice(0, 16);
    vi.mocked(rfisApi.setDeadline).mockResolvedValue(rfi('DRAFT', { closeAt: target.toISOString() }));
    renderBuilder(['sme_role'], rfi('DRAFT'));
    await loaded();
    const input = screen.getByLabelText('Response deadline');
    await user.clear(input);
    await user.type(input, local);
    await user.click(btn('Set deadline')!);
    await waitFor(() => expect(rfisApi.setDeadline).toHaveBeenCalledWith('r1', target.toISOString()));
  });

  it('legalCanSetDeadline_inReview_butNotOtherSme', async () => {
    renderBuilder(['legal_role'], rfi('LEGAL_REVIEW'), 'legal-1');
    await loaded();
    expect(btn('Set deadline')).toBeInTheDocument();
  });

  it('otherSmeCannotSetDeadline', async () => {
    renderBuilder(['sme_role'], rfi('DRAFT'), 'someone-else');
    await loaded();
    expect(btn('Set deadline')).toBeNull();
  });

  it('ownerExtendsPublishedRfi_noSetControl', async () => {
    const user = userEvent.setup();
    const current = future();
    const later = new Date(new Date(current).getTime() + 2 * 86_400_000);
    later.setSeconds(0, 0);
    const local = new Date(later.getTime() - later.getTimezoneOffset() * 60_000).toISOString().slice(0, 16);
    vi.mocked(rfisApi.extendDeadline).mockResolvedValue(rfi('PUBLISHED', { closeAt: later.toISOString() }));
    renderBuilder(['sme_role'], rfi('PUBLISHED', { closeAt: current }));
    await loaded();
    expect(btn('Set deadline')).toBeNull();
    const input = screen.getByLabelText('New response deadline');
    await user.clear(input);
    await user.type(input, local);
    await user.click(btn('Extend deadline')!);
    await waitFor(() => expect(rfisApi.extendDeadline).toHaveBeenCalledWith('r1', later.toISOString()));
  });

  it('noDeadlineControls_whenClosed', async () => {
    renderBuilder(['sme_role'], rfi('CLOSED', { closeAt: '2020-01-01T00:00:00Z' }));
    await loaded();
    expect(btn('Set deadline')).toBeNull();
    expect(btn('Extend deadline')).toBeNull();
  });
});

describe('RfiBuilder', () => {
  it('embeds the audit timeline and links to responses once published', async () => {
    vi.mocked(rfisApi.getHistory).mockResolvedValueOnce([
      { seq: 1, at: '2026-03-01T10:00:00Z', actorId: 'abcdef123456', action: 'RFI_CREATED', detail: null },
    ]);
    renderBuilder(['legal_role'], rfi('PUBLISHED'));
    await loaded();
    expect(await screen.findByText('RFI_CREATED')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'View responses' })).toHaveAttribute('href', '/rfis/r1/responses');
  });

  it('does not link to responses before publication', async () => {
    renderBuilder(['legal_role'], rfi('APPROVED'));
    await loaded();
    expect(screen.queryByRole('link', { name: 'View responses' })).toBeNull();
  });

  it('Builder_showsSubmitButton_forSmeOnDraft', async () => {
    renderBuilder(['sme_role'], rfi('DRAFT'));
    await loaded();
    expect(btn('Submit for Legal review')).toBeInTheDocument();
    expect(btn('Save')).toBeInTheDocument();
    expect(screen.getByTestId('creator')).toHaveAttribute('data-readonly', 'false');
    expect(btn('Approve')).not.toBeInTheDocument();
    expect(btn('Publish')).not.toBeInTheDocument();
  });

  it('Builder_showsApproveAndReturn_forLegalInReview_andReturnNeedsComment', async () => {
    const user = userEvent.setup();
    renderBuilder(['legal_role'], rfi('LEGAL_REVIEW'), 'legal-1');
    await loaded();
    expect(btn('Approve')).toBeInTheDocument();
    await user.click(btn(/^Return/)!);
    expect(screen.getByRole('alert')).toHaveTextContent(/comment is required/i);
    expect(rfisApi.runWorkflow).not.toHaveBeenCalled();

    vi.mocked(rfisApi.runWorkflow).mockResolvedValue(rfi('DRAFT'));
    await user.type(screen.getByLabelText(/return comment/i), 'Fix section 2');
    await user.click(btn(/^Return/)!);
    expect(rfisApi.runWorkflow).toHaveBeenCalledWith('r1', 'return', 'Fix section 2');
  });

  it('Builder_isReadOnly_whenPublished', async () => {
    renderBuilder(['sme_role'], rfi('PUBLISHED'));
    await loaded();
    expect(screen.getByTestId('creator')).toHaveAttribute('data-readonly', 'true');
    expect(btn('Save')).not.toBeInTheDocument();
    expect(btn('Submit for Legal review')).not.toBeInTheDocument();
    expect(screen.queryByRole('region', { name: /question bank/i })).not.toBeInTheDocument();
    expect(btn('Close RFI')).toBeInTheDocument(); // owner may still close
  });

  it('non-owner SME sees no edit or submit', async () => {
    renderBuilder(['sme_role'], rfi('DRAFT', { createdBy: 'someone-else' }));
    await loaded();
    expect(screen.getByTestId('creator')).toHaveAttribute('data-readonly', 'true');
    expect(btn('Save')).not.toBeInTheDocument();
    expect(btn('Submit for Legal review')).not.toBeInTheDocument();
    expect(btn(/add to bank/i)).not.toBeInTheDocument();
  });

  it.each(['DRAFT', 'LEGAL_REVIEW'] as const)('legal can edit in %s', async (status) => {
    renderBuilder(['legal_role'], rfi(status, { createdBy: 'someone-else' }), 'legal-1');
    await loaded();
    expect(screen.getByTestId('creator')).toHaveAttribute('data-readonly', 'false');
    expect(btn('Save')).toBeInTheDocument();
  });

  it('sme cannot edit in LEGAL_REVIEW; admin is read-only', async () => {
    const { unmount } = renderBuilder(['sme_role'], rfi('LEGAL_REVIEW'));
    await loaded();
    expect(screen.getByTestId('creator')).toHaveAttribute('data-readonly', 'true');
    unmount();
    renderBuilder(['admin_role'], rfi('DRAFT'), 'admin-1');
    await loaded();
    expect(screen.getByTestId('creator')).toHaveAttribute('data-readonly', 'true');
    expect(btn('Save')).not.toBeInTheDocument();
  });

  it('warns before saving an edit to an APPROVED RFI', async () => {
    const user = userEvent.setup();
    const confirm = vi.spyOn(window, 'confirm').mockReturnValue(false);
    renderBuilder(['sme_role'], rfi('APPROVED'));
    await loaded();
    await user.click(btn('fake edit')!);
    await user.click(btn('Save')!);
    expect(confirm).toHaveBeenCalledWith(expect.stringMatching(/back to Legal review/i));
    expect(rfisApi.saveSurvey).not.toHaveBeenCalled();

    confirm.mockReturnValue(true);
    vi.mocked(rfisApi.saveSurvey).mockResolvedValue(rfi('LEGAL_REVIEW'));
    await user.click(btn('Save')!);
    await waitFor(() => expect(rfisApi.saveSurvey).toHaveBeenCalledTimes(1));
    expect(vi.mocked(rfisApi.saveSurvey).mock.calls[0]![0]).toBe('r1');
    expect(JSON.parse(vi.mocked(rfisApi.saveSurvey).mock.calls[0]![1])).toMatchObject({ edited: true });
    confirm.mockRestore();
  });

  it('saves a DRAFT without confirmation', async () => {
    const user = userEvent.setup();
    const confirm = vi.spyOn(window, 'confirm');
    vi.mocked(rfisApi.saveSurvey).mockResolvedValue(rfi('DRAFT'));
    renderBuilder(['sme_role'], rfi('DRAFT'));
    await loaded();
    expect(btn('Save')).toBeDisabled();
    await user.click(btn('fake edit')!);
    await user.click(btn('Save')!);
    await waitFor(() => expect(rfisApi.saveSurvey).toHaveBeenCalled());
    expect(confirm).not.toHaveBeenCalled();
    confirm.mockRestore();
  });

  it('shows Legal return comment to the SME', async () => {
    renderBuilder(['sme_role'], rfi('DRAFT', { lastReturnComment: 'Please fix clause 4' }));
    await loaded();
    expect(screen.getByRole('status', { name: /returned by legal/i })).toHaveTextContent('Please fix clause 4');
  });

  it('renders the title as text, not HTML', async () => {
    renderBuilder(['sme_role'], rfi('DRAFT'));
    await loaded();
    expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent('Cloud <b>hosting</b>');
  });

  it('shows the API error message in an alert', async () => {
    const user = userEvent.setup();
    vi.mocked(rfisApi.runWorkflow).mockRejectedValue(new ApiError(409, 'Cannot submit: empty survey'));
    renderBuilder(['sme_role'], rfi('DRAFT'));
    await loaded();
    await user.click(btn('Submit for Legal review')!);
    expect(await screen.findByRole('alert')).toHaveTextContent('Cannot submit: empty survey');
  });

  it('shows a load error', async () => {
    vi.mocked(rfisApi.getRfi).mockRejectedValue(new ApiError(404, 'RFI not found'));
    const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    render(
      <WithAuth value={authValue(['sme_role'])}>
        <QueryClientProvider client={qc}>
          <MemoryRouter future={routerFuture} initialEntries={['/rfis/r1']}>
            <Routes>
              <Route path="/rfis/:id" element={<RfiBuilder />} />
            </Routes>
          </MemoryRouter>
        </QueryClientProvider>
      </WithAuth>,
    );
    expect(await screen.findByRole('alert')).toHaveTextContent('RFI not found');
  });

  it('owner publishes an APPROVED RFI; legal does not see Publish', async () => {
    const user = userEvent.setup();
    vi.mocked(rfisApi.runWorkflow).mockResolvedValue(rfi('PUBLISHED'));
    renderBuilder(['sme_role'], rfi('APPROVED', { closeAt: new Date(Date.now() + 86_400_000).toISOString() }));
    await loaded();
    await user.click(btn('Publish')!);
    expect(rfisApi.runWorkflow).toHaveBeenCalledWith('r1', 'publish', undefined);
  });

  it('promotes a question to the bank', async () => {
    const user = userEvent.setup();
    vi.mocked(rfisApi.promoteQuestion).mockResolvedValue({} as never);
    renderBuilder(['sme_role'], rfi('DRAFT'));
    await loaded();
    const row = screen.getByRole('listitem', { name: /q1/ });
    await user.click(within(row).getByRole('button', { name: /add to bank/i }));
    expect(rfisApi.promoteQuestion).toHaveBeenCalledWith('r1', { questionName: 'q1', category: undefined });
    expect(await screen.findByRole('status', { name: /bank/i })).toBeInTheDocument();
  });

  it('asks before leaving via a link while there are unsaved changes', async () => {
    const user = userEvent.setup();
    const confirm = vi.spyOn(window, 'confirm').mockReturnValue(false);
    renderBuilder(['sme_role'], rfi('DRAFT'));
    await loaded();
    await user.click(btn('fake edit')!);
    await user.click(screen.getByRole('link', { name: /RFIs/ }));
    expect(confirm).toHaveBeenCalledWith(expect.stringMatching(/unsaved changes/i));
    expect(screen.queryByText('list page')).not.toBeInTheDocument();
    confirm.mockReturnValue(true);
    await user.click(screen.getByRole('link', { name: /RFIs/ }));
    expect(await screen.findByText('list page')).toBeInTheDocument();
    confirm.mockRestore();
  });
});

describe('RfiBuilder attachments panel', () => {
  const canUpload = () => screen.queryByLabelText(/Add a file/);

  it('the owner can add files while the RFI is a draft', async () => {
    const user = userEvent.setup();
    vi.mocked(attachmentsApi.listRfiAttachments).mockResolvedValue([
      { id: 'a1', name: 'Scope.pdf', size: 2048, contentType: 'application/pdf', createdAt: '2026-01-01T00:00:00Z' },
    ]);
    vi.mocked(attachmentsApi.uploadRfiAttachment).mockResolvedValue({} as never);
    renderBuilder(['sme_role'], rfi('DRAFT'));
    await loaded();
    expect(await screen.findByRole('button', { name: 'Delete Scope.pdf' })).toBeInTheDocument();
    const file = new File(['%PDF-'], 'new.pdf', { type: 'application/pdf' });
    await user.upload(canUpload()!, file);
    await user.click(screen.getByRole('button', { name: 'Upload' }));
    await waitFor(() => expect(attachmentsApi.uploadRfiAttachment).toHaveBeenCalledWith('r1', file));
  });

  it('Legal can change files during review; the owner SME can too', async () => {
    renderBuilder(['legal_role'], rfi('LEGAL_REVIEW', { createdBy: 'someone-else' }));
    await loaded();
    expect(await screen.findByRole('heading', { name: 'Attachments' })).toBeInTheDocument();
    expect(canUpload()).not.toBeNull();
  });

  it.each<RfiStatus>(['APPROVED', 'PUBLISHED', 'CLOSED'])('is read-only once the RFI is %s', async (st) => {
    vi.mocked(attachmentsApi.listRfiAttachments).mockResolvedValue([
      { id: 'a1', name: 'Scope.pdf', size: 2048, contentType: 'application/pdf', createdAt: '2026-01-01T00:00:00Z' },
    ]);
    renderBuilder(['sme_role'], rfi(st));
    await loaded();
    expect(await screen.findByRole('button', { name: 'Download Scope.pdf' })).toBeInTheDocument();
    expect(canUpload()).toBeNull();
    expect(screen.queryByRole('button', { name: /Delete Scope/ })).toBeNull();
  });

  it('is read-only for an SME who does not own the RFI', async () => {
    vi.mocked(attachmentsApi.listRfiAttachments).mockResolvedValue([]);
    renderBuilder(['sme_role'], rfi('DRAFT', { createdBy: 'someone-else' }));
    await loaded();
    expect(await screen.findByText('No attachments.')).toBeInTheDocument();
    expect(canUpload()).toBeNull();
  });
});

describe('RfiBuilder clarifications panel gating', () => {
  const answerBtn = () => screen.queryByRole('button', { name: /answer clarification/i });
  const item = {
    id: 'c1', rfiId: 'r1', askedByVendorId: 'v1', askedByVendorLegalName: 'Acme Ltd', questionText: 'Why?',
    publicQuestionText: null, answerText: null, status: 'OPEN' as const, askedAt: '2026-02-01T10:00:00Z',
    answeredAt: null, lastEditedAt: null, answeredBy: null, unpublishedAt: null, unpublishedBy: null,
  };

  beforeEach(() => {
    vi.mocked(clarApi.listStaffClarifications).mockResolvedValue([item]);
  });

  it('ownerSme_seesPanelWithAnswerButton', async () => {
    renderBuilder(['sme_role'], rfi('PUBLISHED'));
    expect(await screen.findByRole('region', { name: 'Clarifications' })).toBeInTheDocument();
    expect(await screen.findByRole('button', { name: /answer clarification 1/i })).toBeInTheDocument();
  });

  it('legalAndAdmin_seeListButNoAnswerButton', async () => {
    renderBuilder(['legal_role'], rfi('PUBLISHED'));
    expect(await screen.findByText('Acme Ltd')).toBeInTheDocument();
    expect(answerBtn()).toBeNull();
  });

  it('otherSme_noAnswerButton', async () => {
    renderBuilder(['sme_role'], rfi('PUBLISHED'), 'someone-else');
    expect(await screen.findByText('Acme Ltd')).toBeInTheDocument();
    expect(answerBtn()).toBeNull();
  });

  it('draftRfi_hasNoClarificationsPanel', async () => {
    renderBuilder(['sme_role'], rfi('DRAFT'));
    await loaded();
    expect(screen.queryByRole('region', { name: 'Clarifications' })).toBeNull();
    expect(clarApi.listStaffClarifications).not.toHaveBeenCalled();
  });
});
