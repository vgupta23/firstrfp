import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { QuestionFileModel } from 'survey-core';
import { createSafeModel } from '../survey/safeSurvey';
import { installFileHandlers } from './SurveyFileUpload';

const FILE_ID = '6f1c2d3e-0000-4000-8000-000000000001';

vi.mock('../api/client', async (orig) => ({
  ...(await orig<typeof import('../api/client')>()),
  api: vi.fn(),
  apiBlob: vi.fn(),
}));
import { api, apiBlob } from '../api/client';

const survey = { elements: [{ type: 'file', name: 'proof', title: 'Proof', storeDataAsText: true, maxSize: 999999999 }] };

function setup(opts: Parameters<typeof installFileHandlers>[1]) {
  const model = createSafeModel(survey);
  const cleanup = installFileHandlers(model, opts);
  return { model, cleanup, q: model.getQuestionByName('proof') as QuestionFileModel };
}

const created: string[] = [];
beforeEach(() => {
  vi.clearAllMocks();
  created.length = 0;
  URL.createObjectURL = vi.fn(() => {
    const u = `blob:http://localhost/${created.length}`;
    created.push(u);
    return u;
  });
  URL.revokeObjectURL = vi.fn();
});
afterEach(() => vi.restoreAllMocks());

describe('SurveyJS file answers', () => {
  it('never lets SurveyJS embed file data in the answers', () => {
    const { q } = setup({ rfiId: 'r1' });
    expect(q.storeDataAsText).toBe(false);
    expect(q.maxSize).toBe(25 * 1024 * 1024);
  });

  it('keeps a stricter maxSize from the survey', () => {
    const model = createSafeModel({ elements: [{ type: 'file', name: 'proof', maxSize: 1000 }] });
    installFileHandlers(model, { rfiId: 'r1' });
    expect((model.getQuestionByName('proof') as QuestionFileModel).maxSize).toBe(1000);
  });

  it('uploads each file via the callback and answers attachment:<id>', async () => {
    const upload = vi.fn().mockResolvedValue({ fileId: FILE_ID, name: 'a.pdf', size: 3, contentType: 'application/pdf' });
    const { model, q } = setup({ upload });
    const file = new File(['abc'], 'a.pdf', { type: 'application/pdf' });
    const result = await new Promise<[string, unknown]>((resolve) =>
      model.uploadFiles(q, 'proof', [file], (status: string, data: unknown) => resolve([status, data])),
    );
    expect(upload).toHaveBeenCalledWith(file);
    expect(result[0]).toEqual([{ file, content: `attachment:${FILE_ID}` }]);
    expect(result[1]).toBeUndefined();
  });

  it('stores {name, type, content: attachment:<id>} in the survey data', async () => {
    const upload = vi.fn().mockResolvedValue({ fileId: FILE_ID, name: 'a.pdf', size: 3, contentType: 'application/pdf' });
    const download = vi.fn().mockResolvedValue(new Blob(['abc']));
    const { model, q } = setup({ upload, download });
    q.loadFiles([new File(['abc'], 'a.pdf', { type: 'application/pdf' })]);
        await vi.waitFor(() => expect(model.data.proof).toBeDefined());
    const answer = JSON.stringify(model.data);
    expect(model.data.proof).toEqual([{ name: 'a.pdf', type: 'application/pdf', content: `attachment:${FILE_ID}` }]);
    expect(answer).not.toContain('data:');
    expect(answer).not.toMatch(/Bearer|token/i);
  });

  it('reports an upload failure to SurveyJS as an error', async () => {
    const upload = vi.fn().mockRejectedValue(new Error('File scanning is temporarily unavailable, please try again later'));
    const { model, q } = setup({ upload });
    const result = await new Promise<[string, unknown]>((resolve) =>
      model.uploadFiles(q, 'proof', [new File(['x'], 'a.pdf')], (status: string, data: unknown) => resolve([status, data])),
    );
    expect(result).toEqual([[], ['File scanning is temporarily unavailable, please try again later']]);
  });

  it('default upload posts multipart to the response-attachment endpoint', async () => {
    vi.mocked(api).mockResolvedValue({ fileId: FILE_ID, name: 'a.pdf', size: 3, contentType: 'application/pdf' });
    const { model, q } = setup({ rfiId: 'r 1' });
    const file = new File(['abc'], 'a.pdf', { type: 'application/pdf' });
    await new Promise((resolve) => model.uploadFiles(q, 'proof', [file], (...a: unknown[]) => resolve(a)));
    const [path, init] = vi.mocked(api).mock.calls[0];
    expect(path).toBe('/api/vendor/rfis/r%201/response/attachments');
    expect(init?.method).toBe('POST');
    expect((init?.body as FormData).get('file')).toBe(file);
  });

  it('downloads through apiBlob (token in the header, none in the URL) and hands SurveyJS a blob URL', async () => {
    vi.mocked(apiBlob).mockResolvedValue(new Blob(['abc'], { type: 'application/pdf' }));
    const { model, q } = setup({ rfiId: 'r1' });
    const result = await new Promise<[string, unknown]>((resolve) =>
      model.downloadFile(q, 'proof', { name: 'a.pdf', type: 'application/pdf', content: `attachment:${FILE_ID}` }, (s: string, d: unknown) =>
        resolve([s, d]),
      ),
    );
    expect(apiBlob).toHaveBeenCalledWith(`/api/attachments/${FILE_ID}`);
    expect(String(vi.mocked(apiBlob).mock.calls[0][0])).not.toMatch(/\?|token|Bearer/);
    expect(result[0]).toBe('success');
    expect(String(result[1])).toMatch(/^blob:/);
    expect(String(result[1])).not.toMatch(/^data:/);
  });

  it('refuses to follow data:, http: or malformed content and never calls the API', async () => {
    const download = vi.fn();
    const { model, q } = setup({ download });
    for (const content of ['data:application/pdf;base64,AAAA', 'http://evil.example/x', 'attachment:../../etc', 'attachment:nope', '']) {
      const status = await new Promise<string>((resolve) =>
        model.downloadFile(q, 'proof', { name: 'x', content }, (s: string) => resolve(s)),
      );
      expect(status).toBe('error');
    }
    expect(download).not.toHaveBeenCalled();
  });

  it('reports a failed download as an error', async () => {
    const { model, q } = setup({ download: vi.fn().mockRejectedValue(new Error('nope')) });
    const status = await new Promise<string>((resolve) =>
      model.downloadFile(q, 'proof', { name: 'x', content: `attachment:${FILE_ID}` }, (s: string) => resolve(s)),
    );
    expect(status).toBe('error');
  });

  it('reuses one blob URL per file and revokes it on cleanup', async () => {
    const download = vi.fn().mockResolvedValue(new Blob(['abc']));
    const { model, q, cleanup } = setup({ download });
    const get = () =>
      new Promise<string>((resolve) =>
        model.downloadFile(q, 'proof', { name: 'x', content: `attachment:${FILE_ID}` }, (_s: string, d: unknown) => resolve(String(d))),
      );
    const first = await get();
    const second = await get();
    expect(second).toBe(first);
    expect(download).toHaveBeenCalledTimes(1);
    cleanup.dispose();
    expect(URL.revokeObjectURL).toHaveBeenCalledWith(first);
  });

  it('dispose removes the handlers: install, dispose, install again uploads each file exactly once', async () => {
    const upload = vi.fn().mockResolvedValue({ fileId: FILE_ID, name: 'a.pdf', size: 3, contentType: 'application/pdf' });
    const download = vi.fn().mockResolvedValue(new Blob(['x']));
    const model = createSafeModel(survey);
    const first = installFileHandlers(model, { upload, download });
    first.dispose();
    installFileHandlers(model, { upload, download });
    const q = model.getQuestionByName('proof') as QuestionFileModel;
    const file = new File(['abc'], 'a.pdf', { type: 'application/pdf' });
    await new Promise((resolve) => model.uploadFiles(q, 'proof', [file], (...a: unknown[]) => resolve(a)));
    expect(upload).toHaveBeenCalledTimes(1);
    expect(model.onUploadFiles.length).toBe(1);
    expect(model.onDownloadFile.length).toBe(1);
    expect(model.onClearFiles.length).toBe(0);
  });

  describe('removing files', () => {
    const OTHER = '6f1c2d3e-0000-4000-8000-000000000002';
    const value = [
      { name: 'a.pdf', type: 'application/pdf', content: `attachment:${FILE_ID}` },
      { name: 'b.pdf', type: 'application/pdf', content: `attachment:${OTHER}` },
    ];
    const clear = (model: ReturnType<typeof createSafeModel>, q: QuestionFileModel, fileName: string | null) =>
      new Promise<string>((resolve) => model.clearFiles(q, 'proof', value, fileName as string, (s: string) => resolve(s)));

    it('deletes a file that was never saved right away', async () => {
      const remove = vi.fn().mockResolvedValue(undefined);
      const { model, q } = setup({ rfiId: 'r1', remove });
      expect(await clear(model, q, 'a.pdf')).toBe('success');
      expect(remove).toHaveBeenCalledTimes(1);
      expect(remove).toHaveBeenCalledWith(FILE_ID);
    });

    it('clearing all files deletes every unsaved one', async () => {
      const remove = vi.fn().mockResolvedValue(undefined);
      const { model, q } = setup({ rfiId: 'r1', remove });
      await clear(model, q, null);
      expect(remove.mock.calls.map((c) => c[0]).sort()).toEqual([FILE_ID, OTHER]);
    });

    it('a saved file is only deleted after the next save no longer refers to it', async () => {
      const remove = vi.fn().mockResolvedValue(undefined);
      const saved = JSON.stringify({ proof: [value[0]] });
      const { model, q, cleanup } = setup({ rfiId: 'r1', remove, savedAnswersJson: saved });
      await clear(model, q, 'a.pdf');
      expect(remove).not.toHaveBeenCalled(); // still part of the saved response
      cleanup.afterSave(saved); // a save that still refers to it
      expect(remove).not.toHaveBeenCalled();
      cleanup.afterSave(JSON.stringify({ proof: [] }));
      await vi.waitFor(() => expect(remove).toHaveBeenCalledWith(FILE_ID));
      expect(remove).toHaveBeenCalledTimes(1);
      cleanup.afterSave(JSON.stringify({ proof: [] }));
      expect(remove).toHaveBeenCalledTimes(1);
    });

    it('a failed delete never breaks the survey', async () => {
      const remove = vi.fn().mockRejectedValue(new Error('409'));
      const { model, q } = setup({ rfiId: 'r1', remove });
      expect(await clear(model, q, 'a.pdf')).toBe('success');
    });
  });
});
