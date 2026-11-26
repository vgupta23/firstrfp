import { useEffect, useMemo } from 'react';
import { Survey } from 'survey-react-ui';
import 'survey-core/survey-core.css';
import { createSafeModel } from '../survey/safeSurvey';
import { parseObject } from './surveyJson';
import { useSurveyTheme } from '../survey/surveyTheme';
import { installFileHandlers } from './SurveyFileUpload';

interface Props {
  /** Frozen survey JSON of the version the vendor answered. */
  surveyJson: string;
  answersJson: string;
}

/** Read-only rendering of one vendor response. Always built through createSafeModel. */
export default function ResponseViewer({ surveyJson, answersJson }: Props) {
  const model = useMemo(() => {
    const m = createSafeModel(parseObject(surveyJson), { mode: 'display' });
    m.data = parseObject(answersJson);
    return m;
  }, [surveyJson, answersJson]);
  useSurveyTheme(model);
  // Uploaded files are shown through authenticated downloads (blob URLs), never via stored URLs.
  useEffect(() => installFileHandlers(model, {}).dispose, [model]);
  return (
    <div className="response-viewer">
      <Survey model={model} />
    </div>
  );
}
