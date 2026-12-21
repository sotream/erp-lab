import '@erp/tokens/fonts.css';

import './shell.css';
import { createRoot } from 'react-dom/client';
import App from './App';
import { applyTheme, initialTheme } from './theme';

applyTheme(initialTheme());

createRoot(document.getElementById('root')!).render(<App />);
