import { useEffect, useMemo, useRef } from 'react';
import { Survey } from 'survey-react-ui';
import 'survey-core/survey-core.css';
import { createSafeModel } from '../survey/safeSurvey';
import { parseObject } from './surveyJson';
import { useSurveyTheme } from '../survey/surveyTheme';
import { installFileHandlers, type FileHandlers } from './SurveyFileUpload';

interface Props {
  /** The RFI being answered; file answers are uploaded to its response-attachment endpoint. */
  rfiId: string;
  surveyJson: string;
  /** Existing answers (JSON object text) to pre-fill. */
  answersJson: string;
  /** The vendor's last saved DRAFT answers (changes after every successful save). */
  savedAnswersJson?: string;
  /** The vendor's last SUBMITTED answers: files they refer to are never cleaned up. */
  submittedAnswersJson?: string | null;
  /** Filled with a function running the survey's own validation (shows its errors); true when everything is valid. */
  validateRef?: { current: (() => boolean) | null };
  readOnly: boolean;
  onChange(answers: Record<string, unknown>): void;
}

/**
 * Vendor-facing form. Always built through createSafeModel. The app owns the Save button and all
 * completion messaging: the survey shows every question on one page with no navigation or completed page.
 */
export default function SurveyRespond({
  rfiId,
  surveyJson,
  answersJson,
  savedAnswersJson,
  submittedAnswersJson,
  validateRef,
  readOnly,
  onChange,
}: Props) {
  // Answers seed the model once; later prop changes (e.g. the cache updated after a save) must not reset edits.
  const initialAnswers = useRef(answersJson);
  const savedRef = useRef(savedAnswersJson);
  const submittedRef = useRef(submittedAnswersJson);
  const model = useMemo(() => {
    const m = createSafeModel(parseObject(surveyJson), { mode: readOnly ? 'display' : 'edit' });
    m.showNavigationButtons = 'none';
    m.showCompletedPage = false;
    m.questionsOnPageMode = 'singlePage';
    m.data = parseObject(initialAnswers.current);
    m.onValueChanged.add(() => onChange({ ...m.data }));
    return m;
    // The model is built once per survey; later mode changes are applied below.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [surveyJson]);

  useSurveyTheme(model);

  const handlers = useRef<FileHandlers | null>(null);
  useEffect(() => {
    const h = installFileHandlers(model, {
      rfiId,
      savedAnswersJson: savedRef.current,
      submittedAnswersJson: submittedRef.current,
    });
    handlers.current = h;
    return () => {
      h.dispose();
      handlers.current = null;
    };
  }, [model, rfiId]);

  // After each successful save or submit, files the vendor removed that neither the draft nor the submitted answers
  // refer to are deleted.
  useEffect(() => {
    savedRef.current = savedAnswersJson;
    submittedRef.current = submittedAnswersJson;
    if (savedAnswersJson !== undefined) handlers.current?.afterSave(savedAnswersJson, submittedAnswersJson);
  }, [savedAnswersJson, submittedAnswersJson]);

  useEffect(() => {
    if (!validateRef) return;
    validateRef.current = () => model.validate(true, true);
    return () => {
      validateRef.current = null;
    };
  }, [model, validateRef]);

  useEffect(() => {
    model.mode = readOnly ? 'display' : 'edit';
  }, [model, readOnly]);

  return (
    <div className="survey-respond">
      <Survey model={model} />
    </div>
  );
}
