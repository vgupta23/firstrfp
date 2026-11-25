import { useEffect, useMemo, useRef } from 'react';
import { Survey } from 'survey-react-ui';
import 'survey-core/survey-core.css';
import { createSafeModel } from '../survey/safeSurvey';
import { parseObject } from './surveyJson';

interface Props {
  surveyJson: string;
  /** Existing answers (JSON object text) to pre-fill. */
  answersJson: string;
  readOnly: boolean;
  onChange(answers: Record<string, unknown>): void;
}

/**
 * Vendor-facing form. Always built through createSafeModel. The app owns the Save button and all
 * completion messaging: the survey shows every question on one page with no navigation or completed page.
 */
export default function SurveyRespond({ surveyJson, answersJson, readOnly, onChange }: Props) {
  // Answers seed the model once; later prop changes (e.g. the cache updated after a save) must not reset edits.
  const initialAnswers = useRef(answersJson);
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

  useEffect(() => {
    model.mode = readOnly ? 'display' : 'edit';
  }, [model, readOnly]);

  return (
    <div className="survey-respond">
      <Survey model={model} />
    </div>
  );
}
