import { useEffect, useRef } from 'react';
import { setLicenseKey } from 'survey-core';
import 'survey-core/survey-core.css';
import { SurveyCreator, SurveyCreatorComponent } from 'survey-creator-react';
import 'survey-creator-core/survey-creator-core.css';

const licenseKey = (import.meta.env.VITE_SURVEYJS_LICENSE_KEY as string | undefined)?.trim();
if (licenseKey) setLicenseKey(licenseKey);

interface Props {
  json: object;
  readOnly: boolean;
  onChange(json: object): void;
}

/** SurveyJS Creator bound to a JSON object. Loaded lazily (see RfiBuilder). */
export default function SurveyCreatorPanel({ json, readOnly, onChange }: Props) {
  const creatorRef = useRef<SurveyCreator | null>(null);
  const emitted = useRef<object | null>(null);
  const onChangeRef = useRef(onChange);
  onChangeRef.current = onChange;

  if (!creatorRef.current) {
    const c = new SurveyCreator({
      showLogicTab: false,
      showTranslationTab: false,
      showJSONEditorTab: false,
      isAutoSave: false,
    });
    c.JSON = json;
    c.readOnly = readOnly;
    c.onModified.add(() => {
      const next = JSON.parse(c.text) as object;
      emitted.current = next;
      onChangeRef.current(next);
    });
    creatorRef.current = c;
  }
  const creator = creatorRef.current;

  useEffect(() => {
    creator.readOnly = readOnly;
  }, [creator, readOnly]);

  useEffect(() => {
    if (json === emitted.current) return; // our own edit coming back
    creator.JSON = json;
  }, [creator, json]);

  // The Creator keeps its default light look inside a bordered "paper" container (see theme.css .creator-paper).
  return (
    <div className="creator-paper" data-theme="light">
      <SurveyCreatorComponent creator={creator} />
    </div>
  );
}
