import { Route, Routes } from 'react-router';
import Calculator from './Calculator';
import Detail from './Detail';
import List from './List';
import Prepare from './Prepare';
import './contracts.css';

export default function App() {
  return (
    <Routes>
      <Route index element={<List />} />
      <Route path="calculator" element={<Calculator />} />
      <Route path="new" element={<Prepare />} />
      <Route path=":id" element={<Detail />} />
    </Routes>
  );
}
