import { StrictMode } from 'react';
import { ThemeProvider } from '../theme/ThemeProvider';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { settings } from 'survey-core';
import * as api from '../api/attachments';
import SurveyRespond from './SurveyRespond';

vi.mock('../api/attachments', async (orig) => ({
  ...(await orig<typeof import('../api/attachments')>()),
  uploadResponseFile: vi.fn(),
  downloadAttachment: vi.fn(),
  deleteResponseFile: vi.fn(),
}));

const ID = '6f1c2d3e-0000-4000-8000-000000000001';
const SURVEY = JSON.stringify({ elements: [{ type: 'file', name: 'proof', title: 'Proof' }] });
const answers = { proof: [{ name: 'a.pdf', type: 'application/pdf', content: `attachment:${ID}` }] };

beforeEach(() => {
  vi.clearAllMocks();
  settings.confirmActionFunc = () => true; // SurveyJS asks "are you sure?" before removing a file; answer yes
  vi.mocked(api.uploadResponseFile).mockResolvedValue({ fileId: ID, name: 'a.pdf', size: 5, contentType: 'application/pdf' });
  vi.mocked(api.downloadAttachment).mockResolvedValue(new Blob(['%PDF-']));
  vi.mocked(api.deleteResponseFile).mockResolvedValue(undefined);
  URL.createObjectURL = vi.fn(() => 'blob:x');
  URL.revokeObjectURL = vi.fn();
});

const originalConfirm = settings.confirmActionFunc;
afterEach(() => {
  settings.confirmActionFunc = originalConfirm;
});

describe('SurveyRespond file handlers', () => {
  it('under StrictMode (effects run twice) a chosen file is uploaded exactly once', async () => {
    const user = userEvent.setup();
    const { container } = render(
      <StrictMode>
        <SurveyRespond rfiId="r1" surveyJson={SURVEY} answersJson="{}" readOnly={false} onChange={() => undefined} />
      </StrictMode>,
      { wrapper: ThemeProvider },
    );
    await user.click((await screen.findAllByText(/select file/i))[0]);
    const file = new File(['%PDF-'], 'a.pdf', { type: 'application/pdf' });
    await user.upload(container.querySelector('input[type="file"]') as HTMLInputElement, file);
    await waitFor(() => expect(api.uploadResponseFile).toHaveBeenCalled());
    await new Promise((r) => setTimeout(r, 50));
    expect(api.uploadResponseFile).toHaveBeenCalledTimes(1);
  });

  it('removing a file that was never saved deletes it; a saved one only after the next save', async () => {
    const user = userEvent.setup();
    const props = { rfiId: 'r1', surveyJson: SURVEY, answersJson: JSON.stringify(answers), readOnly: false, onChange: () => undefined };
    const { rerender } = render(<SurveyRespond {...props} savedAnswersJson={JSON.stringify(answers)} />, { wrapper: ThemeProvider });
    await user.click((await screen.findAllByTitle(/remove this file/i))[0]);
    await new Promise((r) => setTimeout(r, 50));
    expect(api.deleteResponseFile).not.toHaveBeenCalled(); // the saved response still refers to it
    rerender(<SurveyRespond {...props} savedAnswersJson="{}" />);
    await waitFor(() => expect(api.deleteResponseFile).toHaveBeenCalledWith('r1', ID));
    expect(api.deleteResponseFile).toHaveBeenCalledTimes(1);
  });

  it('a removed file the SUBMITTED answers still refer to is never deleted', async () => {
    const user = userEvent.setup();
    const props = { rfiId: 'r1', surveyJson: SURVEY, answersJson: JSON.stringify(answers), readOnly: false, onChange: () => undefined };
    const { rerender } = render(
      <SurveyRespond {...props} savedAnswersJson={JSON.stringify(answers)} submittedAnswersJson={JSON.stringify(answers)} />,
      { wrapper: ThemeProvider },
    );
    await user.click((await screen.findAllByTitle(/remove this file/i))[0]);
    // the draft no longer refers to it but the submitted version does
    rerender(<SurveyRespond {...props} savedAnswersJson="{}" submittedAnswersJson={JSON.stringify(answers)} />);
    await new Promise((r) => setTimeout(r, 50));
    expect(api.deleteResponseFile).not.toHaveBeenCalled();
    // once a re-submit replaces the submitted version, the file is released
    rerender(<SurveyRespond {...props} savedAnswersJson="{}" submittedAnswersJson="{}" />);
    await waitFor(() => expect(api.deleteResponseFile).toHaveBeenCalledWith('r1', ID));
  });
});
