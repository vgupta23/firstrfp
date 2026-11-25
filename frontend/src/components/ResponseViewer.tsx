import { useMemo } from 'react';
import { Survey } from 'survey-react-ui';
import 'survey-core/survey-core.css';
import { createSafeModel } from '../survey/safeSurvey';
import { parseObject } from './surveyJson';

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
  return (
    <div className="response-viewer">
      <Survey model={model} />
    </div>
  );
}
