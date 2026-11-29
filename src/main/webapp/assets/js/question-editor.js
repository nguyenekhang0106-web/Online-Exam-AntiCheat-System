function initializeQuestionEditor(){
  if(!document.getElementById('answers')) return;
  const bank=document.querySelector('[name="bank"]');
  const topicInput=document.querySelector('[name="topicCode"]');
  const topicOptions=document.getElementById('question-topic-options');
  const allTopics=document.getElementById('question-topic-source').content.querySelectorAll('option');
  function suggestTopics(){
      topicOptions.replaceChildren();
      for(const option of allTopics){
          if(option.dataset.bank===bank.value)topicOptions.append(option.cloneNode(true));
      }
  }
  bank.addEventListener('change',()=>{topicInput.value='';suggestTopics();});
  suggestTopics();
  const answers=document.getElementById('answers');
  const template=answers.firstElementChild?.cloneNode(true);
  function numberAnswers(){Array.from(answers.children).forEach((f,i)=>{f.querySelector('legend').textContent='Phương án '+(i+1);f.querySelector('[name=correct]').value=i;f.querySelector('.remove').disabled=answers.children.length<=2;});}
  document.getElementById('add').onclick=()=>{if(!template)return;const f=template.cloneNode(true);f.querySelector('textarea').value='';f.querySelector('[name=correct]').checked=false;answers.append(f);numberAnswers();};
  answers.onclick=e=>{if(e.target.matches('.remove') && answers.children.length>2){e.target.closest('fieldset').remove();numberAnswers();}};numberAnswers();
}
initializeQuestionEditor();
document.addEventListener('crud:updated',initializeQuestionEditor);
